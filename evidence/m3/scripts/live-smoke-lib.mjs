// M3 本机部署栈真机冒烟 —— 共享实现（仅 Node 内置模块，无第三方依赖）。
//
// 范围声明：本脚本用于【本机已部署栈】的真机冒烟：本机 Docker Compose
// （Postgres/Redis/server/worker）+ 本机 Vite 5173 的 /api 代理 + server 已配置的真实模型。
// 它【不是 CI 自动化测试】、【不是 H2 内存栈测试】、【不是脚本化模型替身】，
// 也【不代表团队环境验收】。
//
// 数据边界：
// - 临时账号的 email/password 每次运行随机生成，仅在本进程内存使用，不落盘；
// - JWT 仅保存在内存的 Authorization 请求头中；
// - 脚本不读取、不打印模型 API Key（真实密钥由已运行的 server 环境注入）；
// - 失败时不抛出、不记录、不打印原始响应体；输出只由白名单脱敏字段组成；
// - 结果文件不含 email、password、token、projectId，也不含原始 detail/event payload。

import { randomBytes as nodeRandomBytes } from 'node:crypto';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';

export const DEFAULT_BASE_URL = 'http://127.0.0.1:5173/api';
// 默认目标与起始页不是敏感信息；可用 CLI/env 覆盖。
export const DEFAULT_GOAL = '打开页面，读出页面的主标题文字，然后直接结束并汇报标题内容';
export const DEFAULT_START_URL = 'https://example.com';
export const DEFAULT_TITLE = '模型连通性验证';
export const DEFAULT_MAX_STEPS = 4;
export const DEFAULT_DEADLINE_SECONDS = 120;
export const DEFAULT_BUDGET_TOKENS = 60000;
export const DEFAULT_POLL_INTERVAL_MS = 2000;
export const DEFAULT_TIMEOUT_SLACK_MS = 30000;
export const REQUEST_TIMEOUT_MS = 30000;
export const EVENT_PAGE_LIMIT = 500;
export const MAX_EVENT_PAGES = 20;
export const RESULT_SCHEMA_VERSION = 1;
export const RESULT_KIND = 'm3-live-model-smoke';

export const ENV = Object.freeze({
  baseUrl: 'M3_LIVE_BASE_URL',
  output: 'M3_LIVE_OUTPUT',
  goal: 'M3_LIVE_GOAL',
  startUrl: 'M3_LIVE_START_URL',
  title: 'M3_LIVE_TITLE',
  maxSteps: 'M3_LIVE_MAX_STEPS',
  deadlineSeconds: 'M3_LIVE_DEADLINE_SECONDS',
  budgetTokens: 'M3_LIVE_BUDGET_TOKENS',
  expectSteps: 'M3_LIVE_EXPECT_STEPS',
  pollIntervalMs: 'M3_LIVE_POLL_INTERVAL_MS',
  timeoutMs: 'M3_LIVE_TIMEOUT_MS',
});

const CLI_FLAGS = Object.freeze({
  baseUrl: '--base-url',
  output: '--output',
  goal: '--goal',
  startUrl: '--start-url',
  title: '--title',
  maxSteps: '--max-steps',
  deadlineSeconds: '--deadline-seconds',
  budgetTokens: '--budget-tokens',
  expectSteps: '--expect-steps',
  pollIntervalMs: '--poll-interval-ms',
  timeoutMs: '--timeout-ms',
});

const FLAG_TO_FIELD = Object.fromEntries(Object.entries(CLI_FLAGS).map(([field, flag]) => [flag, field]));

export const USAGE = `M3 本机真机冒烟脚本（仅本机部署栈；非 CI / 非 H2 / 非脚本模型 / 非团队环境验收）

用法:
  node evidence/m3/scripts/live-smoke.mjs [选项]

选项（CLI 覆盖同名环境变量）:
  --base-url <url>        API 根地址（env ${ENV.baseUrl}，默认 ${DEFAULT_BASE_URL}）
  --output <file>         脱敏结果 JSON 路径（env ${ENV.output}；默认系统临时目录，不会进仓库）
  --expect-steps <n>      可选断言：要求 stepsUsed === n（env ${ENV.expectSteps}）
  --goal <text>           任务目标（env ${ENV.goal}；默认值非敏感、可覆盖）
  --start-url <url>       起始页，仅 http/https（env ${ENV.startUrl}，默认 ${DEFAULT_START_URL}，可覆盖）
  --title <text>          任务标题（env ${ENV.title}，默认 ${DEFAULT_TITLE}）
  --max-steps <n>         步数上限（env ${ENV.maxSteps}，默认 ${DEFAULT_MAX_STEPS}）
  --deadline-seconds <n>  run 时长上限秒（env ${ENV.deadlineSeconds}，默认 ${DEFAULT_DEADLINE_SECONDS}）
  --budget-tokens <n>     token 预算（env ${ENV.budgetTokens}，默认 ${DEFAULT_BUDGET_TOKENS}）
  --poll-interval-ms <n>  轮询间隔毫秒（env ${ENV.pollIntervalMs}，默认 ${DEFAULT_POLL_INTERVAL_MS}）
  --timeout-ms <n>        客户端轮询截止毫秒（env ${ENV.timeoutMs}，默认 deadlineSeconds*1000 + ${DEFAULT_TIMEOUT_SLACK_MS}）
  -h, --help              显示本帮助并退出，不访问网络、不写结果

默认输出路径（未传 --output/${ENV.output} 时）:
  ${join(tmpdir(), 'm3-live-smoke', '<runId>.json')}

前置条件:
  1) 本机 Docker Compose 正在运行 Postgres/Redis/server/browser-worker；
  2) 本机 Vite（默认 5173）的 /api 代理可用；
  3) server 已配置真实 DeepSeek（密钥仅存在于 server 环境，本脚本不读取、不打印）。

副作用与退出码:
  真实创建临时用户、项目、run、任务、会话及截图/录屏对象，无自动清理；
  临时账号密码与 JWT 只在内存，结果文件只含白名单脱敏摘要。
  退出码 0：run 终态 SUCCEEDED 且可选 --expect-steps 断言通过；1：运行/终态/断言失败；2：参数错误。
`;

export class UsageError extends Error {
  constructor(message) {
    super(message);
    this.name = 'UsageError';
  }
}

function readEnvValue(env, name) {
  const value = env?.[name];
  return typeof value === 'string' && value.trim() !== '' ? value : undefined;
}

function parsePositiveInteger(raw, label, minimum) {
  const text = String(raw).trim();
  if (!/^\d+$/.test(text)) throw new UsageError(`${label} must be an integer >= ${minimum}`);
  const value = Number(text);
  if (!Number.isSafeInteger(value) || value < minimum) {
    throw new UsageError(`${label} must be an integer >= ${minimum}`);
  }
  return value;
}

function parseBaseUrl(raw, label) {
  const text = String(raw).trim();
  let parsed;
  try {
    parsed = new URL(text);
  } catch {
    throw new UsageError(`${label} must be an http(s) URL without credentials, query or hash`);
  }
  if (!['http:', 'https:'].includes(parsed.protocol) || !parsed.hostname
    || parsed.username || parsed.password || parsed.search || parsed.hash) {
    throw new UsageError(`${label} must be an http(s) URL without credentials, query or hash`);
  }
  return text.replace(/\/+$/, '');
}

function parseStartUrl(raw, label) {
  const text = String(raw).trim();
  let parsed;
  try {
    parsed = new URL(text);
  } catch {
    throw new UsageError(`${label} must be an http(s) URL`);
  }
  if (!['http:', 'https:'].includes(parsed.protocol)) throw new UsageError(`${label} must be an http(s) URL`);
  return text;
}

function parseRequiredText(raw, label) {
  const text = String(raw).trim();
  if (text === '') throw new UsageError(`${label} must not be empty`);
  return text;
}

function parseOutputPath(raw, label) {
  const text = String(raw).trim();
  if (text === '' || text === '-') throw new UsageError(`${label} must be a file path`);
  return text;
}

/**
 * 解析 CLI/env 配置。错误消息只包含选项/环境变量名与类型要求，不回显传入值，
 * 既不把疑似密钥的参数打进日志，也避免把非法 URL/路径回显给终端。
 */
export function parseCliConfig(argv = [], env = {}) {
  const args = Array.isArray(argv) ? argv : [];
  if (args.includes('--help') || args.includes('-h')) return { help: true };

  const raw = {};
  const labels = {};
  for (const [field, envName] of Object.entries(ENV)) {
    const value = readEnvValue(env, envName);
    if (value !== undefined) {
      raw[field] = value;
      labels[field] = envName;
    }
  }

  let index = 0;
  while (index < args.length) {
    const arg = args[index];
    index += 1;
    if (typeof arg !== 'string' || !arg.startsWith('--')) throw new UsageError('unexpected positional argument');
    const field = FLAG_TO_FIELD[arg];
    // 不回显未知参数：它可能是用户误拼的 `--password=...` 等疑似凭据。
    if (!field) throw new UsageError('unknown option (run with --help to list supported options)');
    if (index >= args.length) throw new UsageError(`missing value for ${arg}`);
    raw[field] = args[index];
    labels[field] = arg;
    index += 1;
  }

  const labelFor = (field) => labels[field] ?? ENV[field];
  const baseUrl = raw.baseUrl === undefined ? DEFAULT_BASE_URL : parseBaseUrl(raw.baseUrl, labelFor('baseUrl'));
  const output = raw.output === undefined ? null : parseOutputPath(raw.output, labelFor('output'));
  const goal = raw.goal === undefined ? DEFAULT_GOAL : parseRequiredText(raw.goal, labelFor('goal'));
  const startUrl = raw.startUrl === undefined ? DEFAULT_START_URL : parseStartUrl(raw.startUrl, labelFor('startUrl'));
  const title = raw.title === undefined ? DEFAULT_TITLE : parseRequiredText(raw.title, labelFor('title'));
  const maxSteps = raw.maxSteps === undefined
    ? DEFAULT_MAX_STEPS : parsePositiveInteger(raw.maxSteps, labelFor('maxSteps'), 1);
  const deadlineSeconds = raw.deadlineSeconds === undefined
    ? DEFAULT_DEADLINE_SECONDS : parsePositiveInteger(raw.deadlineSeconds, labelFor('deadlineSeconds'), 1);
  const budgetTokens = raw.budgetTokens === undefined
    ? DEFAULT_BUDGET_TOKENS : parsePositiveInteger(raw.budgetTokens, labelFor('budgetTokens'), 1);
  const expectSteps = raw.expectSteps === undefined
    ? null : parsePositiveInteger(raw.expectSteps, labelFor('expectSteps'), 0);
  const pollIntervalMs = raw.pollIntervalMs === undefined
    ? DEFAULT_POLL_INTERVAL_MS : parsePositiveInteger(raw.pollIntervalMs, labelFor('pollIntervalMs'), 1);
  const timeoutMs = raw.timeoutMs === undefined
    ? deadlineSeconds * 1000 + DEFAULT_TIMEOUT_SLACK_MS
    : parsePositiveInteger(raw.timeoutMs, labelFor('timeoutMs'), 1);

  return { baseUrl, output, goal, startUrl, title, maxSteps, deadlineSeconds, budgetTokens, expectSteps, pollIntervalMs, timeoutMs };
}

const RUN_ID_RE = /^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$/;

export function isSafeRunId(value) {
  return typeof value === 'string' && RUN_ID_RE.test(value);
}

/** 默认输出放在系统临时目录（不在仓库工作树内）；只有显式 --output/env 才写指定路径。 */
export function resolveOutputPath(config, runId) {
  if (config?.output) return resolve(config.output);
  return join(tmpdir(), 'm3-live-smoke', `${isSafeRunId(runId) ? runId : 'no-run'}.json`);
}

/** 随机生成一次性注册凭据；密码为 ASCII 可见字符、8–72 位，符合注册接口约束。 */
export function generateTempCredentials(randomBytesImpl = nodeRandomBytes) {
  const stamp = Date.now().toString(36);
  const nonce = randomBytesImpl(18).toString('hex');
  const secret = randomBytesImpl(18).toString('base64url');
  return {
    email: `m3live_${stamp}_${nonce}@example.com`,
    password: `Aa1!${secret}`,
  };
}

export const RUN_STATUSES = Object.freeze([
  'CREATED', 'QUEUED', 'RUNNING', 'WAITING_HUMAN', 'WAITING_CONFIG',
  'WAITING_CONFIRM', 'SUCCEEDED', 'FAILED', 'STOPPED',
]);
const RUN_STATUS_SET = new Set(RUN_STATUSES);

// WAITING_CONFIG 是契约定义的“准终态”（不可自恢复，不会自行进入 SUCCEEDED）；
// 轮询到此即停止并判失败，避免空等到客户端超时。
export const TERMINAL_STATUSES = Object.freeze(['SUCCEEDED', 'FAILED', 'STOPPED', 'WAITING_CONFIG']);
const TERMINAL_STATUS_SET = new Set(TERMINAL_STATUSES);

export function isTerminalStatus(status) {
  return TERMINAL_STATUS_SET.has(status);
}

export const RUN_FAILURE_CODES = Object.freeze([
  'LIMIT_STEPS', 'LIMIT_TIME', 'LIMIT_BUDGET', 'MODEL_ERROR', 'MODEL_OUTPUT_INVALID',
  'MODEL_THROTTLED', 'SESSION_LOST', 'SESSION_EXPIRED', 'REJECTED_TWICE', 'USER_STOP',
  'LOGIN_REQUIRED', 'PROFILE_DELETED', 'INTERNAL',
]);
const RUN_FAILURE_CODE_SET = new Set(RUN_FAILURE_CODES);

export const KNOWN_EVENT_TYPES = Object.freeze([
  'run.created', 'run.step.start', 'agent.action', 'agent.observe',
  'human.takeover', 'human.return', 'confirm.request', 'confirm.resolved',
  'artifact.screenshot', 'run.waiting_config', 'run.finished',
]);
const EVENT_TYPE_SET = new Set(KNOWN_EVENT_TYPES);

const ERROR_CODES = new Set([
  'http-error', 'network-error', 'invalid-response', 'poll-timeout',
  'run-not-succeeded', 'expect-steps-mismatch', 'run-not-terminal', 'unexpected-error',
]);
const ERROR_STAGES = new Set([
  'init', 'register', 'login', 'create-project', 'create-run', 'poll', 'events',
  'assert-status', 'assert-steps',
]);

const SENSITIVE_KEY_RE = /(?:password|passwd|pwd|passcode|secret|token|authorization|auth\b|cookie|session|e-?mail|credential|jwt|api[-_]?key|access[-_]?key|private[-_]?key|project[-_]?id|task[-_]?id)/i;
const EMAIL_RE = /[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+/g;
const JWT_RE = /\beyJ[A-Za-z0-9_-]{4,}\.[A-Za-z0-9_-]{4,}\.[A-Za-z0-9_-]{4,}\b/g;
const BEARER_RE = /\bBearer\s+[A-Za-z0-9._~+/=-]{8,}/gi;
const KEY_VALUE_RE = /((?:["']?(?:password|passwd|pwd|passcode|secret|token|authorization|api[-_]?key)["']?)\s*[:=]\s*["']?)([^\s"',;}{]+)/gi;
const MAX_STRING_LENGTH = 200;
const MAX_ARRAY_ITEMS = 10;
const MAX_OBJECT_KEYS = 20;
const MAX_DEPTH = 3;
const MAX_RECORDED_SCREENSHOTS = 500;

function truncateText(value, maxLength = MAX_STRING_LENGTH) {
  const chars = Array.from(value);
  if (chars.length <= maxLength) return value;
  return chars.slice(0, Math.max(0, maxLength - 1)).join('') + '…';
}

function redactString(value, secrets = []) {
  let output = String(value);
  const known = [...new Set(secrets.filter((item) => typeof item === 'string' && item.length >= 4))]
    .sort((a, b) => b.length - a.length);
  for (const secret of known) output = output.split(secret).join('[REDACTED]');
  output = output.replace(KEY_VALUE_RE, '$1[REDACTED]');
  output = output.replace(BEARER_RE, 'Bearer [REDACTED]');
  output = output.replace(JWT_RE, '[REDACTED_TOKEN]');
  output = output.replace(EMAIL_RE, '[REDACTED_EMAIL]');
  return output;
}

/**
 * 把模型返回的 result 裁成有界的脱敏摘要：敏感 key 整项丢弃，字符串命中
 * 已知凭据/邮箱/JWT/口令键值则替换，限制深度、数组长度、key 数量与字符串长度。
 */
export function sanitizeResultSummary(value, secrets = []) {
  const walk = (item, depth) => {
    if (item === null || item === undefined) return null;
    if (typeof item === 'string') return truncateText(redactString(item, secrets));
    if (typeof item === 'number') return Number.isFinite(item) ? item : null;
    if (typeof item === 'boolean') return item;
    if (typeof item === 'bigint') return truncateText(String(item));
    if (typeof item !== 'object') return null;
    if (depth >= MAX_DEPTH) return '[TRUNCATED]';
    if (Array.isArray(item)) {
      return item.slice(0, MAX_ARRAY_ITEMS).map((entry) => walk(entry, depth + 1));
    }
    const output = {};
    let kept = 0;
    for (const key of Object.keys(item)) {
      if (kept >= MAX_OBJECT_KEYS) break;
      // 模型返回的 JSON 可能包含原型相关键；不要把它们当作普通摘要字段写入。
      if (key === '__proto__' || key === 'constructor' || key === 'prototype') continue;
      if (SENSITIVE_KEY_RE.test(key)) continue;
      const safeKey = truncateText(redactString(key, secrets), 64);
      if (safeKey === '') continue;
      output[safeKey] = walk(item[key], depth + 1);
      kept += 1;
    }
    return output;
  };
  return walk(value, 0);
}

function toNonNegativeInteger(value) {
  return Number.isSafeInteger(value) && value >= 0 ? value : null;
}

function toNonNegativeNumber(value) {
  return typeof value === 'number' && Number.isFinite(value) && value >= 0 ? value : null;
}

function toHttpStatus(value) {
  return Number.isInteger(value) && value >= 100 && value <= 599 ? value : null;
}

function summarizeScreenshots(evidenceScreenshots, eventScreenshotSteps) {
  if (Array.isArray(evidenceScreenshots)) {
    const steps = evidenceScreenshots
      .filter((item) => item && Number.isSafeInteger(item.step) && item.step >= 0)
      .slice(0, MAX_RECORDED_SCREENSHOTS)
      .map((item) => item.step);
    return { count: evidenceScreenshots.length, steps };
  }
  if (Array.isArray(eventScreenshotSteps)) {
    const steps = eventScreenshotSteps
      .filter((step) => Number.isSafeInteger(step) && step >= 0)
      .slice(0, MAX_RECORDED_SCREENSHOTS);
    return { count: steps.length, steps };
  }
  return { count: 0, steps: [] };
}

function sanitizeEventTypeCounts(counts) {
  const output = {};
  if (!counts || typeof counts !== 'object' || Array.isArray(counts)) return output;
  for (const [type, count] of Object.entries(counts)) {
    if (!EVENT_TYPE_SET.has(type)) continue;
    if (!Number.isSafeInteger(count) || count <= 0) continue;
    output[type] = count;
  }
  return output;
}

/**
 * 生成最终写入文件的结果对象。这里只按白名单挑字段；原始 detail/event/响应体
 * 从不传入或只读取明确列出的数值字段，因此任何失败路径都不会把秘密带进结果。
 */
export function makeSanitizedResult(options = {}) {
  const {
    runId = null,
    detail = null,
    expectSteps = null,
    secrets = [],
    error = null,
    errorStage = null,
    httpStatus = null,
    eventTypes = {},
    eventsAvailable = false,
    eventScreenshotSteps = null,
  } = options;
  const safeDetail = detail && typeof detail === 'object' && !Array.isArray(detail) ? detail : null;
  const status = typeof safeDetail?.status === 'string' && RUN_STATUS_SET.has(safeDetail.status) ? safeDetail.status : null;
  const errorCode = typeof safeDetail?.errorCode === 'string' && RUN_FAILURE_CODE_SET.has(safeDetail.errorCode)
    ? safeDetail.errorCode : null;
  const stepsUsed = toNonNegativeInteger(safeDetail?.stepsUsed);
  const maxSteps = toNonNegativeInteger(safeDetail?.maxSteps);
  const expectedSteps = expectSteps === null || expectSteps === undefined ? null : toNonNegativeInteger(expectSteps);
  const stepsMatch = expectedSteps === null || stepsUsed === null ? null : stepsUsed === expectedSteps;
  const safeError = error === null || error === undefined
    ? null : (ERROR_CODES.has(error) ? error : 'unexpected-error');
  const safeStage = typeof errorStage === 'string' && ERROR_STAGES.has(errorStage) ? errorStage : null;
  const ok = safeError === null && status === 'SUCCEEDED' && (expectedSteps === null || stepsMatch === true);
  return {
    schemaVersion: RESULT_SCHEMA_VERSION,
    kind: RESULT_KIND,
    runId: isSafeRunId(runId) ? runId : null,
    status,
    ok,
    error: safeError,
    errorStage: safeStage,
    httpStatus: toHttpStatus(httpStatus),
    errorCode,
    expectSteps: expectedSteps,
    stepsMatch,
    stepsUsed,
    maxSteps,
    tokens: {
      used: toNonNegativeInteger(safeDetail?.tokensUsed),
      input: toNonNegativeInteger(safeDetail?.inputTokens),
      cached: toNonNegativeInteger(safeDetail?.cachedTokens),
      output: toNonNegativeInteger(safeDetail?.outputTokens),
    },
    durationMs: toNonNegativeNumber(safeDetail?.durationMs),
    resultSummary: safeDetail && safeDetail.result !== undefined
      ? sanitizeResultSummary(safeDetail.result, secrets) : null,
    screenshots: summarizeScreenshots(safeDetail?.evidenceScreenshots, eventScreenshotSteps),
    eventTypes: sanitizeEventTypeCounts(eventTypes),
    eventsAvailable: eventsAvailable === true,
  };
}

class SmokeError extends Error {
  constructor(code, { stage = null, httpStatus = null, causeCode = null } = {}) {
    super(code);
    this.name = 'SmokeError';
    this.code = code;
    this.stage = stage;
    this.httpStatus = httpStatus;
    this.causeCode = causeCode;
  }
}

function safeCauseCode(error) {
  const raw = error?.cause?.code ?? error?.code
    ?? (error?.name === 'TimeoutError' ? 'REQUEST_TIMEOUT' : error?.name)
    ?? 'NETWORK_ERROR';
  return typeof raw === 'string' && /^[A-Za-z][A-Za-z0-9_.:-]{0,63}$/.test(raw) ? raw : 'NETWORK_ERROR';
}

function describeFailure(error, fallbackStage) {
  if (error instanceof SmokeError) {
    return {
      code: ERROR_CODES.has(error.code) ? error.code : 'unexpected-error',
      stage: ERROR_STAGES.has(error.stage) ? error.stage : (ERROR_STAGES.has(fallbackStage) ? fallbackStage : null),
      httpStatus: toHttpStatus(error.httpStatus),
      causeCode: typeof error.causeCode === 'string' ? error.causeCode : null,
    };
  }
  return {
    code: 'unexpected-error',
    stage: ERROR_STAGES.has(fallbackStage) ? fallbackStage : null,
    httpStatus: null,
    causeCode: null,
  };
}

function numberText(value) {
  return Number.isSafeInteger(value) && value >= 0 ? String(value) : '?';
}

/**
 * 执行一次真机冒烟并返回脱敏结果。网络/协议/断言错误都会被吸收成 ok=false 的结果；
 * 调用方（CLI）只需按 result.ok 决定退出码并写结果文件。
 *
 * deps 仅供测试或高级调用注入：{ fetchImpl, log, randomBytesImpl, now, sleep }。
 */
export async function runLiveSmoke(config, deps = {}) {
  const fetchImpl = deps.fetchImpl ?? globalThis.fetch;
  const log = typeof deps.log === 'function' ? deps.log : () => {};
  const randomBytesImpl = deps.randomBytesImpl ?? nodeRandomBytes;
  const now = typeof deps.now === 'function' ? deps.now : Date.now;
  const sleep = typeof deps.sleep === 'function'
    ? deps.sleep : (ms) => new Promise((resolveSleep) => setTimeout(resolveSleep, ms));
  const emit = (line) => {
    try {
      log(line);
    } catch {
      // 日志输出失败不影响冒烟流程与脱敏结果。
    }
  };

  const secrets = [];
  let stage = 'init';
  let runId = null;
  let lastDetail = null;
  let eventTypes = {};
  let eventsAvailable = false;
  let eventScreenshotSteps = [];

  const callApi = async (method, path, body, headers) => {
    let response;
    try {
      response = await fetchImpl(config.baseUrl + path, {
        method,
        headers: { 'Content-Type': 'application/json', ...(headers ?? {}) },
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
      });
    } catch (error) {
      // 只保留错误代码，绝不记录 error.message / 请求头 / 请求体。
      throw new SmokeError('network-error', { stage, causeCode: safeCauseCode(error) });
    }
    let text = '';
    try {
      text = await response.text();
    } catch {
      throw new SmokeError('network-error', { stage, httpStatus: response.status, causeCode: 'RESPONSE_READ_ERROR' });
    }
    let data = null;
    let jsonOk = true;
    if (text.length > 0) {
      try {
        data = JSON.parse(text);
      } catch {
        jsonOk = false;
        data = null;
      }
    }
    return { status: response.status, data, jsonOk };
  };

  const expectHttp = (response, allowed) => {
    if (!allowed.includes(response.status)) {
      throw new SmokeError('http-error', { stage, httpStatus: response.status });
    }
  };

  const requireObject = (response) => {
    if (!response.jsonOk || response.data === null || typeof response.data !== 'object' || Array.isArray(response.data)) {
      throw new SmokeError('invalid-response', { stage, httpStatus: response.status });
    }
    return response.data;
  };

  try {
    const credentials = generateTempCredentials(randomBytesImpl);
    secrets.push(credentials.email, credentials.password);

    stage = 'register';
    const registerRes = await callApi('POST', '/auth/register', {
      email: credentials.email,
      password: credentials.password,
      displayName: 'M3 Live Smoke',
    });
    expectHttp(registerRes, [201]);
    emit(`register: HTTP ${registerRes.status}`);

    stage = 'login';
    const loginRes = await callApi('POST', '/auth/login', {
      email: credentials.email,
      password: credentials.password,
    });
    expectHttp(loginRes, [200]);
    const login = requireObject(loginRes);
    if (typeof login.token !== 'string' || login.token.length === 0 || login.token.length > 8192) {
      throw new SmokeError('invalid-response', { stage, httpStatus: loginRes.status });
    }
    const token = login.token;
    secrets.push(token);
    emit(`login: HTTP ${loginRes.status}`);
    // JWT 只驻留内存；不写入结果、不打印、不落日志。
    const authHeaders = { Authorization: `Bearer ${token}` };

    stage = 'create-project';
    const projectRes = await callApi('POST', '/projects', { name: `模型连通性验证-${Date.now()}` }, authHeaders);
    expectHttp(projectRes, [201]);
    const project = requireObject(projectRes);
    if (typeof project.id !== 'string' || project.id.length === 0 || project.id.length > 256) {
      throw new SmokeError('invalid-response', { stage, httpStatus: projectRes.status });
    }
    emit(`create project: HTTP ${projectRes.status}`);
    const projectHeaders = { ...authHeaders, 'X-Project-Id': project.id };

    stage = 'create-run';
    const runRes = await callApi('POST', '/runs', {
      goal: config.goal,
      startUrl: config.startUrl,
      title: config.title,
      maxSteps: config.maxSteps,
      deadlineSeconds: config.deadlineSeconds,
      budgetTokens: config.budgetTokens,
    }, projectHeaders);
    expectHttp(runRes, [200, 201, 202]);
    const job = requireObject(runRes);
    if (!isSafeRunId(job.runId) || !RUN_STATUS_SET.has(job.status)) {
      throw new SmokeError('invalid-response', { stage, httpStatus: runRes.status });
    }
    runId = job.runId;
    emit(`create run: HTTP ${runRes.status} runId=${runId} initialStatus=${job.status}`);

    stage = 'poll';
    const pollDeadline = now() + config.timeoutMs;
    let detail = null;
    let timedOut = false;
    let pollCount = 0;
    while (true) {
      const pollRes = await callApi('GET', `/runs/${encodeURIComponent(runId)}`, undefined, projectHeaders);
      expectHttp(pollRes, [200]);
      const data = requireObject(pollRes);
      if (!RUN_STATUS_SET.has(data.status)) throw new SmokeError('invalid-response', { stage, httpStatus: pollRes.status });
      detail = data;
      lastDetail = data;
      pollCount += 1;
      emit(`poll ${pollCount}: status=${data.status} step=${numberText(data.stepsUsed)}/${numberText(data.maxSteps)} tokens=${numberText(data.tokensUsed)}`);
      if (isTerminalStatus(data.status)) break;
      const remaining = pollDeadline - now();
      if (remaining <= 0) {
        timedOut = true;
        break;
      }
      await sleep(Math.min(config.pollIntervalMs, remaining));
    }

    if (timedOut) {
      emit(`failed during poll: poll-timeout (status=${detail.status})`);
      return makeSanitizedResult({
        runId,
        detail,
        expectSteps: config.expectSteps,
        secrets,
        error: 'poll-timeout',
        errorStage: 'poll',
      });
    }

    // 只统计事件类型与截图步号；原始事件 payload 不离开循环、不进入结果。
    stage = 'events';
    try {
      let afterSeq = 0;
      const counts = {};
      const shotSteps = [];
      let pages = 0;
      let complete = false;
      while (pages < MAX_EVENT_PAGES) {
        pages += 1;
        const eventsRes = await callApi(
          'GET',
          `/runs/${encodeURIComponent(runId)}/events?afterSeq=${afterSeq}&limit=${EVENT_PAGE_LIMIT}`,
          undefined,
          projectHeaders,
        );
        expectHttp(eventsRes, [200]);
        const page = requireObject(eventsRes);
        if (!Array.isArray(page.items)) throw new SmokeError('invalid-response', { stage, httpStatus: eventsRes.status });
        let lastSeq = afterSeq;
        for (const item of page.items) {
          if (!item || typeof item !== 'object') continue;
          if (Number.isSafeInteger(item.seq) && item.seq > lastSeq) lastSeq = item.seq;
          if (typeof item.type !== 'string' || !EVENT_TYPE_SET.has(item.type)) continue;
          counts[item.type] = (counts[item.type] ?? 0) + 1;
          if (item.type === 'artifact.screenshot' && Number.isSafeInteger(item.step) && item.step >= 0) {
            shotSteps.push(item.step);
          }
        }
        if (!page.hasMore) {
          complete = true;
          break;
        }
        if (page.items.length === 0) {
          complete = false;
          break;
        }
        const next = Number.isSafeInteger(page.nextAfterSeq) && page.nextAfterSeq > afterSeq
          ? page.nextAfterSeq : lastSeq;
        if (!Number.isSafeInteger(next) || next <= afterSeq) {
          complete = false;
          break;
        }
        afterSeq = next;
        if (pages >= MAX_EVENT_PAGES) {
          complete = false;
          break;
        }
      }
      eventTypes = counts;
      eventScreenshotSteps = shotSteps;
      eventsAvailable = complete;
      const total = Object.values(counts).reduce((sum, count) => sum + count, 0);
      emit(`events: ${total} items, ${Object.keys(counts).length} types${complete ? '' : ' (incomplete)'}`);
    } catch (error) {
      const info = describeFailure(error, 'events');
      emit(`events unavailable: ${info.code}${info.httpStatus !== null ? ` HTTP ${info.httpStatus}` : ''}${info.causeCode ? ` (${info.causeCode})` : ''}`);
      eventTypes = {};
      eventScreenshotSteps = [];
      eventsAvailable = false;
    }

    stage = 'assert-status';
    let error = null;
    let errorStage = null;
    if (detail.status !== 'SUCCEEDED') {
      error = 'run-not-succeeded';
      errorStage = 'assert-status';
    } else if (!isTerminalStatus(detail.status)) {
      error = 'run-not-terminal';
      errorStage = 'assert-status';
    } else if (config.expectSteps !== null && detail.stepsUsed !== config.expectSteps) {
      error = 'expect-steps-mismatch';
      errorStage = 'assert-steps';
    }
    if (error) {
      const safeCode = typeof detail.errorCode === 'string' && RUN_FAILURE_CODE_SET.has(detail.errorCode)
        ? ` errorCode=${detail.errorCode}` : '';
      emit(`failed during ${errorStage}: ${error} (status=${detail.status}${safeCode})`);
    }
    return makeSanitizedResult({
      runId,
      detail,
      expectSteps: config.expectSteps,
      secrets,
      error,
      errorStage,
      eventTypes,
      eventsAvailable,
      eventScreenshotSteps,
    });
  } catch (error) {
    const info = describeFailure(error, stage);
    emit(`failed during ${info.stage ?? 'unknown'}: ${info.code}${info.httpStatus !== null ? ` HTTP ${info.httpStatus}` : ''}${info.causeCode ? ` (${info.causeCode})` : ''}`);
    return makeSanitizedResult({
      runId,
      detail: lastDetail,
      expectSteps: config.expectSteps,
      secrets,
      error: info.code,
      errorStage: info.stage,
      httpStatus: info.httpStatus,
    });
  }
}

/** 仅输出脱敏结果中的白名单字段，供终端终态行使用。 */
export function formatResultForLog(result) {
  const parts = [];
  if (result.runId) parts.push(`runId=${result.runId}`);
  parts.push(`status=${result.status ?? 'none'}`);
  parts.push(`ok=${result.ok}`);
  if (result.error) parts.push(`error=${result.error}`);
  if (result.errorStage) parts.push(`stage=${result.errorStage}`);
  if (result.httpStatus !== null) parts.push(`http=${result.httpStatus}`);
  if (result.errorCode) parts.push(`errorCode=${result.errorCode}`);
  parts.push(`stepsUsed=${result.stepsUsed ?? 'null'}/${result.maxSteps ?? 'null'}`);
  if (result.expectSteps !== null) {
    parts.push(`expectSteps=${result.expectSteps}`);
    parts.push(`stepsMatch=${result.stepsMatch}`);
  }
  parts.push(`tokensUsed=${result.tokens.used ?? 'null'}`);
  parts.push(`durationMs=${result.durationMs ?? 'null'}`);
  parts.push(`screenshots=${result.screenshots.count}`);
  const eventTotal = Object.values(result.eventTypes).reduce((sum, count) => sum + count, 0);
  parts.push(`events=${eventTotal}`);
  return parts.join(' ');
}
