// live-smoke 轻量自动化测试：
// - 只用 node:test + 本机回环 mock HTTP + 子进程 spawn，不连接真实模型/Docker/团队环境；
// - 覆盖：脱敏与大小限制、CLI/env 参数、--help/usage 退出码、终态成功/失败、
//   --expect-steps 断言、轮询超时、HTTP 错误不泄漏原始响应体、events 失败降级、凭据随机性。
// - 测试中的 MOCK.* 全部是假哨兵值；真实运行时不使用这些固定值。

import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { isAbsolute, join, relative, resolve } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import {
  DEFAULT_BASE_URL,
  DEFAULT_BUDGET_TOKENS,
  DEFAULT_DEADLINE_SECONDS,
  DEFAULT_GOAL,
  DEFAULT_MAX_STEPS,
  DEFAULT_POLL_INTERVAL_MS,
  DEFAULT_START_URL,
  DEFAULT_TIMEOUT_SLACK_MS,
  DEFAULT_TITLE,
  ENV,
  UsageError,
  generateTempCredentials,
  isTerminalStatus,
  makeSanitizedResult,
  parseCliConfig,
  resolveOutputPath,
  sanitizeResultSummary,
} from './live-smoke-lib.mjs';

const SCRIPT = fileURLToPath(new URL('./live-smoke.mjs', import.meta.url));
const REPO_ROOT = resolve(fileURLToPath(new URL('../../../', import.meta.url)));

const MOCK = Object.freeze({
  runId: '11111111-1111-4111-8111-111111111111',
  projectId: 'PROJECT_ID_SENTINEL_0001',
  taskId: 'TASK_ID_SENTINEL_0001',
  sessionId: 'SESSION_ID_SENTINEL_0001',
  token: 'eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.MOCK_TOKEN_SECRET_MARKER',
  rawErrorMessage: 'RAW_ERROR_MESSAGE_SENTINEL',
  eventPayload: 'EVENT_PAYLOAD_SENTINEL',
  objectKey: 'SNAP_OBJECT_KEY_SENTINEL',
  s3Key: 'S3_KEY_SENTINEL',
  unexpectedRoute: 'UNEXPECTED_ROUTE_SENTINEL',
  rawResponse: 'RAW_RESPONSE_BODY_SENTINEL',
  otherEmail: 'other.person@example.org',
});

const STATIC_RAW_MARKERS = Object.freeze({
  projectId: MOCK.projectId,
  taskId: MOCK.taskId,
  sessionId: MOCK.sessionId,
  eventPayload: MOCK.eventPayload,
  s3Key: MOCK.s3Key,
  rawErrorMessage: MOCK.rawErrorMessage,
  objectKeyPrefix: MOCK.objectKey,
  unexpectedRoute: MOCK.unexpectedRoute,
  rawResponse: MOCK.rawResponse,
  deepNested: 'NESTED_TOO_DEEP_SENTINEL',
  tokenMarker: 'MOCK_TOKEN_SECRET_MARKER',
  jwtPrefix: 'eyJhbGci',
});

const EXPECTED_RESULT_KEYS = [
  'durationMs', 'error', 'errorCode', 'errorStage', 'eventTypes', 'eventsAvailable',
  'expectSteps', 'httpStatus', 'kind', 'maxSteps', 'ok', 'resultSummary', 'runId',
  'schemaVersion', 'screenshots', 'status', 'stepsMatch', 'stepsUsed', 'tokens',
];

function sendJson(res, status, body) {
  if (res.writableEnded) return;
  res.statusCode = status;
  res.setHeader('Content-Type', 'application/json');
  res.end(JSON.stringify(body));
}

function createMockHandler(options = {}) {
  const {
    runId = MOCK.runId,
    finalStatus = 'SUCCEEDED',
    stepsUsed = 3,
    maxSteps = 4,
    pollRunningTimes = 1,
    errorCode = null,
    registerFailure = false,
    eventsFailure = false,
  } = options;
  let registeredEmail = '';
  let registeredPassword = '';
  let polls = 0;

  return async ({ req, res, url, record, requests }) => {
    const { method } = req;
    const path = url.pathname;
    const authorized = record.headers.authorization === `Bearer ${MOCK.token}`;
    const projectAuthorized = authorized && record.headers['x-project-id'] === MOCK.projectId;
    const unauthorized = () => sendJson(res, 401, { error: 'MOCK_AUTH_FAILED', raw: MOCK.rawResponse });

    if (method === 'POST' && path === '/api/auth/register') {
      const body = record.body;
      const emailOk = typeof body?.email === 'string' && /^m3live_[a-z0-9_]+@example\.com$/.test(body.email);
      const passwordOk = typeof body?.password === 'string' && /^[\x21-\x7e]{8,72}$/.test(body.password)
        && /[A-Za-z]/.test(body.password) && /\d/.test(body.password);
      if (!emailOk || !passwordOk) {
        return sendJson(res, 400, { error: 'MOCK_INVALID_REGISTER', raw: MOCK.rawResponse });
      }
      registeredEmail = body.email;
      registeredPassword = body.password;
      if (registerFailure) {
        return sendJson(res, 500, {
          error: 'INTERNAL_ERROR',
          raw: MOCK.rawResponse,
          echoEmail: registeredEmail,
          echoPassword: registeredPassword,
        });
      }
      return sendJson(res, 201, { id: 1, email: registeredEmail, displayName: body.displayName });
    }

    if (method === 'POST' && path === '/api/auth/login') {
      const registerReq = requests.find((item) => item.method === 'POST' && item.path === '/api/auth/register');
      const matches = Boolean(registerReq)
        && record.body?.email === registerReq.body?.email
        && record.body?.password === registerReq.body?.password;
      if (!matches) return sendJson(res, 401, { error: 'MOCK_LOGIN_MISMATCH', raw: MOCK.rawResponse });
      return sendJson(res, 200, {
        token: MOCK.token,
        tokenType: 'Bearer',
        expiresIn: 7200,
        user: { id: 1, email: registeredEmail, displayName: 'M3 Live Smoke' },
      });
    }

    if (method === 'POST' && path === '/api/projects') {
      if (!authorized) return unauthorized();
      return sendJson(res, 201, { id: MOCK.projectId, name: record.body?.name, role: 'OWNER' });
    }

    if (method === 'POST' && path === '/api/runs') {
      if (!projectAuthorized) return unauthorized();
      const body = record.body;
      const bodyOk = typeof body?.goal === 'string' && typeof body?.startUrl === 'string'
        && typeof body?.title === 'string' && Number.isSafeInteger(body?.maxSteps)
        && Number.isSafeInteger(body?.deadlineSeconds) && Number.isSafeInteger(body?.budgetTokens);
      if (!bodyOk) return sendJson(res, 400, { error: 'MOCK_INVALID_RUN_BODY', raw: MOCK.rawResponse });
      return sendJson(res, 202, { taskId: MOCK.taskId, runId, status: 'QUEUED' });
    }

    if (method === 'GET' && path === `/api/runs/${runId}`) {
      if (!projectAuthorized) return unauthorized();
      polls += 1;
      const running = polls <= pollRunningTimes;
      const status = running ? 'RUNNING' : finalStatus;
      const resultObj = {
        '主标题': 'Example Domain',
        '页面标题': 'Example Domain',
        'URL': 'https://example.com/',
        contactLine: `Example Domain contact ${registeredEmail} password=${registeredPassword} token ${MOCK.token} ${MOCK.otherEmail}`,
        otherContact: MOCK.otherEmail,
        echoEmail: registeredEmail,
        password: registeredPassword,
        token: MOCK.token,
        nested: {
          deeper: { deepest: { tooDeep: 'NESTED_TOO_DEEP_SENTINEL' } },
          arr: Array.from({ length: 12 }, (_, index) => `item-${index}`),
        },
        longText: '长'.repeat(400),
      };
      return sendJson(res, 200, {
        runId,
        taskId: MOCK.taskId,
        status,
        sessionId: MOCK.sessionId,
        sessionStatus: 'ACTIVE',
        controlVersion: 0,
        stepsUsed: running ? Math.min(1, stepsUsed) : stepsUsed,
        maxSteps,
        budgetTokens: 60000,
        tokensUsed: running ? 100 : 4465,
        inputTokens: running ? 80 : 3958,
        cachedTokens: running ? 20 : 1920,
        outputTokens: running ? 20 : 507,
        durationMs: running ? null : 9885,
        result: running ? null : resultObj,
        errorCode: running ? null : errorCode,
        errorMessage: running ? null : (finalStatus === 'SUCCEEDED' ? null : MOCK.rawErrorMessage),
        failureSeq: running ? null : 42,
        evidenceScreenshots: Array.from({ length: running ? Math.min(1, stepsUsed) : stepsUsed }, (_, index) => ({
          step: index + 1,
          objectKey: `${MOCK.objectKey}-${index + 1}`,
        })),
        startedAt: 1798275935906,
        deadlineAt: 1798276055838,
        finishedAt: running ? null : 1798275945791,
        evidenceRetentionUntil: 1800867945791,
        createdAt: 1798275935838,
      });
    }

    if (method === 'GET' && path === `/api/runs/${runId}/events`) {
      if (!projectAuthorized) return unauthorized();
      if (eventsFailure) {
        return sendJson(res, 500, { error: 'MOCK_EVENTS_FAILURE', raw: MOCK.rawResponse, echoEmail: registeredEmail });
      }
      const items = [];
      let seq = 0;
      const push = (type, step, extra = {}) => {
        items.push({
          seq: ++seq,
          type,
          ...(step === null ? {} : { step }),
          ...extra,
          payload: { raw: MOCK.eventPayload, token: MOCK.token, email: registeredEmail },
        });
      };
      push('run.created', null);
      for (let step = 1; step <= stepsUsed; step += 1) {
        push('run.step.start', step);
        push('agent.action', step);
        push('agent.observe', step);
        push('artifact.screenshot', step, { screenshotKey: `${MOCK.s3Key}-${step}`, mimeType: 'image/jpeg' });
      }
      // 历史真机 run 的第 4 轮只有 finish 收口：一次 step.start + run.finished，没有 agent.action。
      push('run.step.start', stepsUsed + 1);
      push('run.finished', null, { status: finalStatus, result: { raw: MOCK.eventPayload } });
      return sendJson(res, 200, { runId, items, nextAfterSeq: seq, hasMore: false });
    }

    return sendJson(res, 404, { error: 'MOCK_UNEXPECTED_ROUTE', raw: MOCK.unexpectedRoute });
  };
}

async function startMock(handler) {
  const requests = [];
  const server = createServer(async (req, res) => {
    const chunks = [];
    try {
      for await (const chunk of req) chunks.push(chunk);
    } catch {
      // 忽略请求体读取失败；由测试断言暴露异常。
    }
    const text = Buffer.concat(chunks).toString('utf8');
    let body = null;
    if (text.length > 0) {
      try {
        body = JSON.parse(text);
      } catch {
        body = null;
      }
    }
    const url = new URL(req.url ?? '/', 'http://127.0.0.1');
    const record = { method: req.method, url: req.url, path: url.pathname, searchParams: url.searchParams, headers: req.headers, body };
    requests.push(record);
    try {
      await handler({ req, res, url, record, requests });
    } catch {
      if (!res.writableEnded) sendJson(res, 500, { error: 'MOCK_HANDLER_FAILURE', raw: MOCK.rawResponse });
    }
  });
  await new Promise((resolveListen, rejectListen) => {
    server.once('error', rejectListen);
    server.listen(0, '127.0.0.1', () => resolveListen());
  });
  const { port } = server.address();
  return {
    baseUrl: `http://127.0.0.1:${port}/api`,
    requests,
    close: () => new Promise((resolveClose) => {
      server.close(() => resolveClose());
      server.closeAllConnections?.();
    }),
  };
}

function cleanEnv(extra = {}) {
  const env = { ...process.env };
  for (const key of Object.keys(env)) {
    if (key.startsWith('M3_LIVE_')) delete env[key];
  }
  return { ...env, ...extra };
}

async function runCli(args, { env = {}, timeoutMs = 20000 } = {}) {
  return await new Promise((resolveRun, rejectRun) => {
    const child = spawn(process.execPath, [SCRIPT, ...args], {
      env: cleanEnv(env),
      windowsHide: true,
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    let stdout = '';
    let stderr = '';
    child.stdout.setEncoding('utf8');
    child.stderr.setEncoding('utf8');
    child.stdout.on('data', (chunk) => { stdout += chunk; });
    child.stderr.on('data', (chunk) => { stderr += chunk; });
    const timer = setTimeout(() => {
      child.kill();
      rejectRun(new Error(`CLI test timed out after ${timeoutMs}ms`));
    }, timeoutMs);
    child.on('error', (error) => {
      clearTimeout(timer);
      rejectRun(error);
    });
    child.on('close', (code, signal) => {
      clearTimeout(timer);
      resolveRun({ code, signal, stdout, stderr });
    });
  });
}

function makeTempDir(t, prefix = 'm3-live-smoke-test-') {
  const dir = mkdtempSync(join(tmpdir(), prefix));
  t.after(() => {
    try {
      rmSync(dir, { recursive: true, force: true });
    } catch {
      // 清理失败不覆盖测试主结果。
    }
  });
  return dir;
}

function assertExactResultKeys(result) {
  assert.deepEqual(Object.keys(result).sort(), EXPECTED_RESULT_KEYS);
}

function assertNoLeak(text, secrets, label) {
  for (const [name, marker] of [...Object.entries(STATIC_RAW_MARKERS), ...Object.entries(secrets)]) {
    if (typeof marker !== 'string' || marker.length === 0) continue;
    assert.equal(text.includes(marker), false, `${label} leaked ${name}`);
  }
}

function dynamicSecretsFrom(requests) {
  const registerReq = requests.find((item) => item.method === 'POST' && item.path === '/api/auth/register');
  assert.ok(registerReq, 'temporary credentials should be sent to register');
  assert.equal(typeof registerReq.body?.email, 'string', 'register email should be present');
  assert.equal(typeof registerReq.body?.password, 'string', 'register password should be present');
  return {
    email: registerReq.body.email,
    password: registerReq.body.password,
    token: MOCK.token,
    otherEmail: MOCK.otherEmail,
  };
}

test('CLI/env configuration: defaults, env, overrides, and rejection of bad values', () => {
  const defaults = parseCliConfig([], {});
  assert.equal(defaults.help, undefined);
  assert.equal(defaults.baseUrl, DEFAULT_BASE_URL);
  assert.equal(defaults.output, null);
  assert.equal(defaults.goal, DEFAULT_GOAL);
  assert.equal(defaults.startUrl, DEFAULT_START_URL);
  assert.equal(defaults.title, DEFAULT_TITLE);
  assert.equal(defaults.maxSteps, DEFAULT_MAX_STEPS);
  assert.equal(defaults.deadlineSeconds, DEFAULT_DEADLINE_SECONDS);
  assert.equal(defaults.budgetTokens, DEFAULT_BUDGET_TOKENS);
  assert.equal(defaults.expectSteps, null);
  assert.equal(defaults.pollIntervalMs, DEFAULT_POLL_INTERVAL_MS);
  assert.equal(defaults.timeoutMs, DEFAULT_DEADLINE_SECONDS * 1000 + DEFAULT_TIMEOUT_SLACK_MS);

  // 默认输出在系统临时目录，不在仓库工作树内；显式 output 才写指定位置。
  const defaultOutput = resolveOutputPath(defaults, MOCK.runId);
  assert.equal(isAbsolute(defaultOutput), true);
  assert.equal(defaultOutput.endsWith(`${MOCK.runId}.json`), true);
  const rel = relative(REPO_ROOT, defaultOutput);
  assert.equal(rel.startsWith('..') || isAbsolute(rel), true, 'default output must stay outside the git worktree');

  const blankEnv = parseCliConfig([], { M3_LIVE_BASE_URL: '   ', M3_LIVE_EXPECT_STEPS: '' });
  assert.equal(blankEnv.baseUrl, DEFAULT_BASE_URL);
  assert.equal(blankEnv.expectSteps, null);

  const environment = {
    M3_LIVE_BASE_URL: 'http://127.0.0.1:6001/api/',
    M3_LIVE_OUTPUT: 'out-from-env.json',
    M3_LIVE_GOAL: 'env goal',
    M3_LIVE_START_URL: 'https://example.org/start?x=1',
    M3_LIVE_TITLE: 'env title',
    M3_LIVE_MAX_STEPS: '6',
    M3_LIVE_DEADLINE_SECONDS: '30',
    M3_LIVE_BUDGET_TOKENS: '12000',
    M3_LIVE_EXPECT_STEPS: '5',
    M3_LIVE_POLL_INTERVAL_MS: '25',
    M3_LIVE_TIMEOUT_MS: '4500',
  };
  const fromEnv = parseCliConfig([], environment);
  assert.equal(fromEnv.baseUrl, 'http://127.0.0.1:6001/api');
  assert.equal(fromEnv.output, 'out-from-env.json');
  assert.equal(resolveOutputPath(fromEnv, null), resolve('out-from-env.json'));
  assert.equal(fromEnv.goal, 'env goal');
  assert.equal(fromEnv.startUrl, 'https://example.org/start?x=1');
  assert.equal(fromEnv.title, 'env title');
  assert.equal(fromEnv.maxSteps, 6);
  assert.equal(fromEnv.deadlineSeconds, 30);
  assert.equal(fromEnv.budgetTokens, 12000);
  assert.equal(fromEnv.expectSteps, 5);
  assert.equal(fromEnv.pollIntervalMs, 25);
  assert.equal(fromEnv.timeoutMs, 4500);

  const overridden = parseCliConfig([
    '--base-url', 'http://127.0.0.1:7002/api',
    '--output', 'out-from-cli.json',
    '--goal', 'cli goal',
    '--start-url', 'https://example.net/',
    '--title', 'cli title',
    '--max-steps', '7',
    '--deadline-seconds', '31',
    '--budget-tokens', '13000',
    '--expect-steps', '6',
    '--poll-interval-ms', '30',
    '--timeout-ms', '5000',
  ], environment);
  assert.equal(overridden.baseUrl, 'http://127.0.0.1:7002/api');
  assert.equal(overridden.output, 'out-from-cli.json');
  assert.equal(resolveOutputPath(overridden, null), resolve('out-from-cli.json'));
  assert.equal(overridden.goal, 'cli goal');
  assert.equal(overridden.startUrl, 'https://example.net/');
  assert.equal(overridden.title, 'cli title');
  assert.equal(overridden.maxSteps, 7);
  assert.equal(overridden.deadlineSeconds, 31);
  assert.equal(overridden.budgetTokens, 13000);
  assert.equal(overridden.expectSteps, 6);
  assert.equal(overridden.pollIntervalMs, 30);
  assert.equal(overridden.timeoutMs, 5000);

  assert.equal(ENV.baseUrl, 'M3_LIVE_BASE_URL');
  assert.equal(parseCliConfig(['--help'], {}).help, true);
  assert.equal(parseCliConfig(['--bogus', '--help'], {}).help, true);
  assert.equal(parseCliConfig(['-h'], {}).help, true);

  for (const argv of [
    ['--expect-steps', '-1'],
    ['--expect-steps', 'abc'],
    ['--max-steps', '0'],
    ['--deadline-seconds', '0'],
    ['--budget-tokens', '-5'],
    ['--poll-interval-ms', '0'],
    ['--timeout-ms', '0'],
    ['--start-url', 'file:///etc/passwd'],
    ['--output', '-'],
    ['--goal', '   '],
    ['--title', '   '],
    ['--unknown-flag'],
    ['--output'],
    ['positional'],
  ]) {
    assert.throws(() => parseCliConfig(argv, {}), UsageError);
  }
  assert.throws(
    () => parseCliConfig(['--base-url', 'ftp://user:TOPSECRETVALUE@example.com/api'], {}),
    (error) => error instanceof UsageError && error.message.includes('--base-url') && !error.message.includes('TOPSECRETVALUE'),
  );
  assert.throws(
    () => parseCliConfig(['--password=TOPSECRETVALUE'], {}),
    (error) => error instanceof UsageError && !error.message.includes('TOPSECRETVALUE') && !error.message.includes('password'),
  );
  assert.throws(
    () => parseCliConfig([], { M3_LIVE_MAX_STEPS: 'zero' }),
    (error) => error instanceof UsageError && error.message.includes('M3_LIVE_MAX_STEPS') && !error.message.includes('zero'),
  );

  for (const status of ['SUCCEEDED', 'FAILED', 'STOPPED', 'WAITING_CONFIG']) {
    assert.equal(isTerminalStatus(status), true, `${status} should stop polling`);
  }
  for (const status of ['CREATED', 'QUEUED', 'RUNNING', 'WAITING_HUMAN', 'WAITING_CONFIRM']) {
    assert.equal(isTerminalStatus(status), false, `${status} must not be treated as terminal`);
  }
});

test('temporary credentials are random and register-compatible', () => {
  const first = generateTempCredentials();
  const second = generateTempCredentials();
  assert.equal(/^m3live_[a-z0-9_]+@example\.com$/.test(first.email), true);
  assert.equal(/^[\x21-\x7e]{8,72}$/.test(first.password), true);
  assert.equal(/[A-Za-z]/.test(first.password) && /\d/.test(first.password), true);
  assert.equal(first.email === second.email, false, 'temp emails should differ between runs');
  assert.equal(first.password === second.password, false, 'temp passwords should differ between runs');
});

test('result summary sanitizer drops sensitive keys, redacts strings, and bounds size', () => {
  const summary = sanitizeResultSummary({
    title: 'Example Domain',
    Email: 'hidden@example.org',
    password: 'plain-password-value',
    note: 'reach me at bob@example.org or password=plain-password-value and Bearer abcdefgh12345',
    Known: 'prefix KnownSecretValue123 suffix',
    nested: { level2: { level3: { deep: 'too-deep-value' } } },
    list: Array.from({ length: 15 }, (_, index) => `row-${index}`),
    long: 'x'.repeat(400),
  }, ['KnownSecretValue123']);
  assert.equal(summary.title, 'Example Domain');
  assert.equal('Email' in summary, false);
  assert.equal('password' in summary, false);
  assert.equal(summary.note.includes('bob@example.org'), false);
  assert.equal(summary.note.includes('plain-password-value'), false);
  assert.equal(summary.note.includes('Bearer abcdefgh12345'), false);
  assert.equal(summary.Known.includes('KnownSecretValue123'), false);
  assert.equal(summary.nested.level2.level3, '[TRUNCATED]');
  assert.equal(summary.list.length, 10);
  assert.equal(Array.from(summary.long).length <= 200, true);
  assert.equal(JSON.stringify(summary).includes('hidden@example.org'), false);

  const protoPayload = JSON.parse('{"__proto__":{"polluted":true},"constructor":"constructor-value","prototype":"prototype-value","safe":"kept"}');
  const protoSummary = sanitizeResultSummary(protoPayload);
  assert.equal(protoSummary.safe, 'kept');
  assert.equal(Object.prototype.hasOwnProperty.call(protoSummary, '__proto__'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(protoSummary, 'constructor'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(protoSummary, 'prototype'), false);
  assert.equal(Object.prototype.polluted, undefined);
});

test('makeSanitizedResult keeps only whitelisted fields and never raw detail fields', () => {
  const dirtyDetail = {
    runId: MOCK.runId,
    taskId: MOCK.taskId,
    sessionId: MOCK.sessionId,
    projectId: MOCK.projectId,
    status: 'FAILED',
    errorCode: 'MODEL_ERROR',
    errorMessage: MOCK.rawErrorMessage,
    stepsUsed: 2,
    maxSteps: 4,
    tokensUsed: 10,
    inputTokens: 6,
    cachedTokens: 0,
    outputTokens: 4,
    durationMs: 5,
    result: {
      plain: 'ok',
      password: 'plain-password-value',
      email: 'leak@example.org',
      mixed: 'mail leak@example.org',
    },
    evidenceScreenshots: [{ step: 1, objectKey: `${MOCK.objectKey}-1` }],
    rawExtra: MOCK.rawResponse,
  };
  const result = makeSanitizedResult({
    runId: MOCK.runId,
    detail: dirtyDetail,
    secrets: [],
    error: 'run-not-succeeded',
    errorStage: 'assert-status',
  });
  assertExactResultKeys(result);
  assert.equal(result.status, 'FAILED');
  assert.equal(result.error, 'run-not-succeeded');
  assert.equal(result.errorStage, 'assert-status');
  assert.equal(result.errorCode, 'MODEL_ERROR');
  assert.equal(result.ok, false);
  assert.equal(result.stepsUsed, 2);
  assert.equal(result.stepsMatch, null);
  assert.equal(result.resultSummary.plain, 'ok');
  assert.equal(result.resultSummary.mixed, 'mail [REDACTED_EMAIL]');
  assert.equal('password' in result.resultSummary, false);
  assert.equal('email' in result.resultSummary, false);
  assert.deepEqual(result.screenshots, { count: 1, steps: [1] });
  const raw = JSON.stringify(result);
  for (const marker of [MOCK.rawErrorMessage, MOCK.rawResponse, MOCK.objectKey, MOCK.taskId, MOCK.sessionId, MOCK.projectId, 'leak@example.org', 'plain-password-value']) {
    assert.equal(raw.includes(marker), false, 'sanitized result leaked raw marker');
  }

  const unknownCode = makeSanitizedResult({ detail: { status: 'SUCCEEDED', stepsUsed: 2, errorCode: 'NOT_ALLOWED' } });
  assert.equal(unknownCode.errorCode, null);
  assert.equal(unknownCode.ok, true);
  assert.equal(unknownCode.resultSummary, null);
  const mismatch = makeSanitizedResult({ detail: { status: 'SUCCEEDED', stepsUsed: 3 }, expectSteps: 4 });
  assert.equal(mismatch.ok, false);
  assert.equal(mismatch.stepsMatch, false);
  assert.equal(mismatch.expectSteps, 4);
});

test('CLI happy path: polls RUNNING until terminal SUCCEEDED, exits 0, writes only sanitized result', async (t) => {
  const mock = await startMock(createMockHandler({ pollRunningTimes: 2, stepsUsed: 3, maxSteps: 4 }));
  t.after(() => mock.close());
  const dir = makeTempDir(t);
  const output = join(dir, 'result.json');
  try {
    const run = await runCli([
      '--base-url', mock.baseUrl,
      '--output', output,
      '--poll-interval-ms', '20',
      '--timeout-ms', '5000',
    ]);
    assert.equal(run.code, 0, 'happy path should exit 0');
    assert.equal(run.signal, null);
    assert.equal(run.stderr, '', 'successful run should keep stderr empty');
    assert.equal(run.stdout.includes('live smoke passed:'), true);
    assert.equal(existsSync(output), true);

    const rawText = readFileSync(output, 'utf8');
    const result = JSON.parse(rawText);
    assertExactResultKeys(result);
    assert.equal(result.schemaVersion, 1);
    assert.equal(result.kind, 'm3-live-model-smoke');
    assert.equal(result.runId, MOCK.runId);
    assert.equal(result.status, 'SUCCEEDED');
    assert.equal(result.ok, true);
    assert.equal(result.error, null);
    assert.equal(result.errorStage, null);
    assert.equal(result.httpStatus, null);
    assert.equal(result.errorCode, null);
    assert.equal(result.expectSteps, null);
    assert.equal(result.stepsMatch, null);
    assert.equal(result.stepsUsed, 3);
    assert.equal(result.maxSteps, 4);
    assert.deepEqual(result.tokens, { used: 4465, input: 3958, cached: 1920, output: 507 });
    assert.equal(result.durationMs, 9885);
    assert.deepEqual(result.screenshots, { count: 3, steps: [1, 2, 3] });
    assert.deepEqual(result.eventTypes, {
      'run.created': 1,
      'run.step.start': 4,
      'agent.action': 3,
      'agent.observe': 3,
      'artifact.screenshot': 3,
      'run.finished': 1,
    });
    assert.equal(result.eventsAvailable, true);

    const summary = result.resultSummary;
    assert.equal(summary['主标题'], 'Example Domain');
    assert.equal(summary['页面标题'], 'Example Domain');
    assert.equal(summary.URL, 'https://example.com/');
    assert.equal(summary.contactLine.includes('[REDACTED]'), true);
    assert.equal(summary.otherContact, '[REDACTED_EMAIL]');
    assert.equal('echoEmail' in summary, false);
    assert.equal('password' in summary, false);
    assert.equal('token' in summary, false);
    assert.equal(summary.nested.deeper.deepest, '[TRUNCATED]');
    assert.equal(summary.nested.arr.length, 10);
    assert.equal(Array.from(summary.longText).length <= 200, true);

    // 轮询两次 RUNNING 后到 SUCCEEDED 即停（恰好 3 次 GET），事件只取一次。
    const pollRequests = mock.requests.filter((item) => item.method === 'GET' && item.path === `/api/runs/${MOCK.runId}`);
    assert.equal(pollRequests.length, 3);
    const eventRequests = mock.requests.filter((item) => item.method === 'GET' && item.path === `/api/runs/${MOCK.runId}/events`);
    assert.equal(eventRequests.length, 1);
    assert.equal(eventRequests[0].searchParams.get('afterSeq'), '0');
    assert.equal(eventRequests[0].searchParams.get('limit'), '500');

    const registerReq = mock.requests.find((item) => item.method === 'POST' && item.path === '/api/auth/register');
    const loginReq = mock.requests.find((item) => item.method === 'POST' && item.path === '/api/auth/login');
    const runsReq = mock.requests.find((item) => item.method === 'POST' && item.path === '/api/runs');
    assert.ok(registerReq && loginReq && runsReq);
    assert.equal(loginReq.body.email === registerReq.body.email, true, 'login must reuse temporary email from memory');
    assert.equal(loginReq.body.password === registerReq.body.password, true, 'login must reuse temporary password from memory');
    assert.equal(runsReq.headers.authorization === `Bearer ${MOCK.token}`, true, 'runs request must carry Authorization header');
    assert.equal(runsReq.headers['x-project-id'] === MOCK.projectId, true, 'runs request must carry X-Project-Id header');
    assert.equal(runsReq.body.goal === DEFAULT_GOAL, true);
    assert.equal(runsReq.body.startUrl === DEFAULT_START_URL, true);
    assert.equal(runsReq.body.title === DEFAULT_TITLE, true);
    assert.equal(runsReq.body.maxSteps === 4, true);
    assert.equal(runsReq.body.deadlineSeconds === 120, true);
    assert.equal(runsReq.body.budgetTokens === 60000, true);

    const secrets = {
      email: registerReq.body.email,
      password: registerReq.body.password,
      token: MOCK.token,
      otherEmail: MOCK.otherEmail,
    };
    assertNoLeak(run.stdout, secrets, 'stdout');
    assertNoLeak(run.stderr, secrets, 'stderr');
    assertNoLeak(rawText, secrets, 'result file');
  } finally {
    await mock.close();
  }
});

test('--expect-steps: passes on exact stepsUsed, fails on mismatch, and credentials differ per run', async (t) => {
  const dir = makeTempDir(t);

  const matchMock = await startMock(createMockHandler({ pollRunningTimes: 1, stepsUsed: 3 }));
  const matchOut = join(dir, 'expect-match.json');
  let matchSecrets;
  try {
    const run = await runCli([
      '--base-url', matchMock.baseUrl,
      '--output', matchOut,
      '--expect-steps', '3',
      '--poll-interval-ms', '20',
      '--timeout-ms', '5000',
    ]);
    assert.equal(run.code, 0, 'matching --expect-steps should exit 0');
    assert.equal(run.stderr, '');
    const raw = readFileSync(matchOut, 'utf8');
    const result = JSON.parse(raw);
    assertExactResultKeys(result);
    assert.equal(result.ok, true);
    assert.equal(result.expectSteps, 3);
    assert.equal(result.stepsMatch, true);
    assert.equal(result.error, null);
    assert.equal(result.status, 'SUCCEEDED');
    matchSecrets = dynamicSecretsFrom(matchMock.requests);
    assertNoLeak(run.stdout, matchSecrets, 'match stdout');
    assertNoLeak(run.stderr, matchSecrets, 'match stderr');
    assertNoLeak(raw, matchSecrets, 'match result file');
  } finally {
    await matchMock.close();
  }

  const mismatchMock = await startMock(createMockHandler({ pollRunningTimes: 1, stepsUsed: 3 }));
  const mismatchOut = join(dir, 'expect-mismatch.json');
  let mismatchSecrets;
  try {
    const run = await runCli([
      '--base-url', mismatchMock.baseUrl,
      '--output', mismatchOut,
      '--expect-steps', '4',
      '--poll-interval-ms', '20',
      '--timeout-ms', '5000',
    ]);
    assert.equal(run.code, 1, 'mismatching --expect-steps must exit 1');
    assert.equal(run.stderr.includes('expect-steps-mismatch'), true);
    const raw = readFileSync(mismatchOut, 'utf8');
    const result = JSON.parse(raw);
    assertExactResultKeys(result);
    assert.equal(result.status, 'SUCCEEDED');
    assert.equal(result.ok, false);
    assert.equal(result.error, 'expect-steps-mismatch');
    assert.equal(result.errorStage, 'assert-steps');
    assert.equal(result.expectSteps, 4);
    assert.equal(result.stepsUsed, 3);
    assert.equal(result.stepsMatch, false);
    assert.equal(result.errorCode, null);
    assert.equal(result.eventsAvailable, true);
    mismatchSecrets = dynamicSecretsFrom(mismatchMock.requests);
    assertNoLeak(run.stdout, mismatchSecrets, 'mismatch stdout');
    assertNoLeak(run.stderr, mismatchSecrets, 'mismatch stderr');
    assertNoLeak(raw, mismatchSecrets, 'mismatch result file');
  } finally {
    await mismatchMock.close();
  }

  assert.equal(matchSecrets.email === mismatchSecrets.email, false, 'temp email must be random per run');
  assert.equal(matchSecrets.password === mismatchSecrets.password, false, 'temp password must be random per run');
});

test('terminal non-SUCCEEDED statuses exit 1 with sanitized diagnostics and event/screenshot summaries', async (t) => {
  const cases = [
    { finalStatus: 'FAILED', errorCode: 'MODEL_ERROR', stepsUsed: 1, eventTotal: 7 },
    { finalStatus: 'STOPPED', errorCode: 'USER_STOP', stepsUsed: 2, eventTotal: 11 },
    { finalStatus: 'WAITING_CONFIG', errorCode: null, stepsUsed: 0, eventTotal: 3 },
  ];
  for (const item of cases) {
    const mock = await startMock(createMockHandler({
      finalStatus: item.finalStatus,
      errorCode: item.errorCode,
      stepsUsed: item.stepsUsed,
      pollRunningTimes: 1,
    }));
    const dir = makeTempDir(t);
    const output = join(dir, `${item.finalStatus}.json`);
    try {
      const run = await runCli([
        '--base-url', mock.baseUrl,
        '--output', output,
        '--poll-interval-ms', '15',
        '--timeout-ms', '5000',
      ]);
      assert.equal(run.code, 1, `${item.finalStatus} must exit 1`);
      assert.equal(run.stderr.includes('run-not-succeeded'), true, `${item.finalStatus} stderr should carry safe diagnostic`);
      const raw = readFileSync(output, 'utf8');
      const result = JSON.parse(raw);
      assertExactResultKeys(result);
      assert.equal(result.status, item.finalStatus);
      assert.equal(result.ok, false);
      assert.equal(result.error, 'run-not-succeeded');
      assert.equal(result.errorStage, 'assert-status');
      assert.equal(result.errorCode, item.errorCode);
      assert.equal(result.stepsUsed, item.stepsUsed);
      assert.equal(result.eventsAvailable, true);
      assert.equal(Object.values(result.eventTypes).reduce((sum, count) => sum + count, 0), item.eventTotal);
      assert.equal(result.eventTypes['run.finished'], 1);
      assert.equal(result.screenshots.count, item.stepsUsed);
      assert.equal(result.screenshots.steps.length, item.stepsUsed);
      const secrets = dynamicSecretsFrom(mock.requests);
      assertNoLeak(run.stdout, secrets, `${item.finalStatus} stdout`);
      assertNoLeak(run.stderr, secrets, `${item.finalStatus} stderr`);
      assertNoLeak(raw, secrets, `${item.finalStatus} result file`);
    } finally {
      await mock.close();
    }
  }
});

test('poll timeout while RUNNING exits 1, skips events, and writes sanitized poll-timeout result', async (t) => {
  const mock = await startMock(createMockHandler({ pollRunningTimes: 100000 }));
  const dir = makeTempDir(t);
  const output = join(dir, 'timeout.json');
  try {
    const run = await runCli([
      '--base-url', mock.baseUrl,
      '--output', output,
      '--poll-interval-ms', '20',
      '--timeout-ms', '180',
    ]);
    assert.equal(run.code, 1, 'poll timeout must exit 1');
    assert.equal(run.stderr.includes('poll-timeout'), true);
    const raw = readFileSync(output, 'utf8');
    const result = JSON.parse(raw);
    assertExactResultKeys(result);
    assert.equal(result.runId, MOCK.runId);
    assert.equal(result.status, 'RUNNING');
    assert.equal(result.ok, false);
    assert.equal(result.error, 'poll-timeout');
    assert.equal(result.errorStage, 'poll');
    assert.equal(result.httpStatus, null);
    assert.equal(result.errorCode, null);
    assert.equal(result.durationMs, null);
    assert.equal(result.eventsAvailable, false);
    assert.deepEqual(result.eventTypes, {});
    // mock 的 RUNNING detail 已带第 1 步截图；超时结果只保留已有截图的步号摘要。
    assert.deepEqual(result.screenshots, { count: 1, steps: [1] });
    assert.equal(result.resultSummary, null);
    const polls = mock.requests.filter((request) => request.method === 'GET' && request.path === `/api/runs/${MOCK.runId}`);
    assert.equal(polls.length >= 1, true);
    assert.equal(mock.requests.some((request) => request.path.endsWith('/events')), false, 'no events request after timeout');
    const secrets = dynamicSecretsFrom(mock.requests);
    assertNoLeak(run.stdout, secrets, 'timeout stdout');
    assertNoLeak(run.stderr, secrets, 'timeout stderr');
    assertNoLeak(raw, secrets, 'timeout result file');
  } finally {
    await mock.close();
  }
});

test('HTTP failure exits 1 and never leaks raw response body, echoed credentials, or server messages', async (t) => {
  const mock = await startMock(createMockHandler({ registerFailure: true }));
  const dir = makeTempDir(t);
  const output = join(dir, 'http-error.json');
  let secrets;
  try {
    const run = await runCli(['--base-url', mock.baseUrl, '--output', output]);
    assert.equal(run.code, 1, 'HTTP failure must exit 1');
    assert.equal(run.stderr.includes('http-error'), true);
    assert.equal(mock.requests.length, 1, 'must stop immediately after register failure');
    const raw = readFileSync(output, 'utf8');
    const result = JSON.parse(raw);
    assertExactResultKeys(result);
    assert.equal(result.runId, null);
    assert.equal(result.status, null);
    assert.equal(result.ok, false);
    assert.equal(result.error, 'http-error');
    assert.equal(result.errorStage, 'register');
    assert.equal(result.httpStatus, 500);
    assert.equal(result.errorCode, null);
    assert.equal(result.stepsUsed, null);
    assert.equal(result.maxSteps, null);
    assert.equal(result.resultSummary, null);
    assert.equal(result.eventsAvailable, false);
    assert.deepEqual(result.eventTypes, {});
    assert.deepEqual(result.screenshots, { count: 0, steps: [] });
    assert.deepEqual(result.tokens, { used: null, input: null, cached: null, output: null });
    secrets = dynamicSecretsFrom(mock.requests);
    assert.equal(raw.includes('INTERNAL_ERROR'), false);
    assertNoLeak(run.stdout, secrets, 'http-error stdout');
    assertNoLeak(run.stderr, secrets, 'http-error stderr');
    assertNoLeak(raw, secrets, 'http-error result file');
  } finally {
    await mock.close();
  }
});

test('events fetch failure is non-fatal for SUCCEEDED run and still yields sanitized exit 0 result', async (t) => {
  const mock = await startMock(createMockHandler({ eventsFailure: true, pollRunningTimes: 0, stepsUsed: 3 }));
  const dir = makeTempDir(t);
  const output = join(dir, 'events-failed.json');
  try {
    const run = await runCli([
      '--base-url', mock.baseUrl,
      '--output', output,
      '--poll-interval-ms', '20',
      '--timeout-ms', '5000',
    ]);
    assert.equal(run.code, 0, 'events failure should not flip a SUCCEEDED run to failure');
    assert.equal(run.stdout.includes('events unavailable: http-error HTTP 500'), true);
    const raw = readFileSync(output, 'utf8');
    const result = JSON.parse(raw);
    assertExactResultKeys(result);
    assert.equal(result.status, 'SUCCEEDED');
    assert.equal(result.ok, true);
    assert.equal(result.error, null);
    assert.equal(result.eventsAvailable, false);
    assert.deepEqual(result.eventTypes, {});
    // 事件不可用时回退到 run detail 的 evidenceScreenshots 步号。
    assert.deepEqual(result.screenshots, { count: 3, steps: [1, 2, 3] });
    const secrets = dynamicSecretsFrom(mock.requests);
    assertNoLeak(run.stdout, secrets, 'events-failure stdout');
    assertNoLeak(run.stderr, secrets, 'events-failure stderr');
    assertNoLeak(raw, secrets, 'events-failure result file');
  } finally {
    await mock.close();
  }
});

test('--help exits 0 without network/write; invalid CLI args exit 2 and never echo bad values', async (t) => {
  const dir = makeTempDir(t);
  const output = join(dir, 'never-written.json');
  const help = await runCli(['--help', '--base-url', 'not a url', '--output', output]);
  assert.equal(help.code, 0, '--help should exit 0');
  assert.equal(help.stderr, '');
  assert.equal(help.stdout.includes('非 CI'), true);
  assert.equal(help.stdout.includes('非团队环境验收'), true);
  assert.equal(help.stdout.includes('无自动清理'), true);
  assert.equal(help.stdout.includes('--expect-steps'), true);
  assert.equal(help.stdout.includes('M3_LIVE_OUTPUT'), true);
  assert.equal(existsSync(output), false, '--help must not write an output file');

  const bad = await runCli([
    '--expect-steps', 'abc',
    '--base-url', 'http://127.0.0.1:1/api',
    '--output', output,
    '--timeout-ms', '200',
  ]);
  assert.equal(bad.code, 2, 'invalid arguments should exit 2');
  assert.equal(bad.stdout, '');
  assert.equal(bad.stderr.includes('usage error'), true);
  assert.equal(bad.stderr.includes('abc'), false, 'usage error must not echo invalid values');
  assert.equal(bad.stderr.includes('http://127.0.0.1:1'), false, 'usage error must not echo other argument values');
  assert.equal(existsSync(output), false, 'invalid arguments must not write an output file');
});
