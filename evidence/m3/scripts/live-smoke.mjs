#!/usr/bin/env node
// M3 本机部署栈真机冒烟入口（local live smoke）。
//
// 重要边界：
// - 这是【本机部署栈】真机冒烟：本机 Docker Compose（Postgres/Redis/server/worker）
//   + 本机 Vite 5173 /api 代理 + server 已配置的真实 DeepSeek。
// - 不是 CI 自动化、不是 H2 内存栈、不是脚本模型替身、不是团队环境验收。
// - 会在真实服务中创建临时用户、项目、run、任务、会话及截图/录屏对象，没有自动清理。
// - 临时 email/password 随机生成且不落盘；JWT 只保存在内存；脚本不读取、不打印 API Key。
// - 失败时只输出白名单错误码/阶段/HTTP 状态与安全诊断，绝不打印原始响应体、
//   email、password、token；结果文件同样只含脱敏摘要。
// - 只有 run 终态为 SUCCEEDED 且可选的 --expect-steps 断言通过时，退出码才为 0。
//
// 用法、参数/环境变量与默认值见 --help 或 ./live-smoke-lib.mjs 的 USAGE。
// 默认结果写入 OS 临时目录（不在 git 工作树内），不会默认生成仓库文件；
// 需要归档证据时请显式传 --output（或 M3_LIVE_OUTPUT）。

import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import {
  UsageError,
  USAGE,
  parseCliConfig,
  resolveOutputPath,
  runLiveSmoke,
  formatResultForLog,
} from './live-smoke-lib.mjs';

function safeErrorLabel(error) {
  const raw = error?.code ?? error?.name ?? 'Error';
  return typeof raw === 'string' && /^[A-Za-z0-9_]+$/.test(raw) ? raw : 'Error';
}

async function main() {
  let config;
  try {
    config = parseCliConfig(process.argv.slice(2), process.env);
  } catch (error) {
    if (error instanceof UsageError) {
      // UsageError 只包含选项名/类型要求，不回显参数值（避免疑似凭据进日志）。
      console.error(`live smoke usage error: ${error.message}`);
      console.error('Run with --help for usage.');
      return 2;
    }
    console.error(`live smoke usage error (${safeErrorLabel(error)})`);
    return 2;
  }

  if (config.help) {
    console.log(USAGE.trimEnd());
    return 0;
  }

  const result = await runLiveSmoke(config, {
    log: (line) => console.log(line),
  });

  const outputPath = resolveOutputPath(config, result.runId);
  let writeError = null;
  try {
    mkdirSync(dirname(outputPath), { recursive: true });
    // result 已由 makeSanitizedResult 按白名单构造，仅写脱敏摘要。
    writeFileSync(outputPath, `${JSON.stringify(result, null, 2)}\n`, { encoding: 'utf8', mode: 0o600 });
  } catch (error) {
    writeError = error;
  }

  const summary = formatResultForLog(result);
  if (writeError) {
    console.error(`live smoke failed to write sanitized result (${safeErrorLabel(writeError)})`);
    console.error(`live smoke result: ${summary}`);
    return 1;
  }

  if (result.ok) {
    console.log(`live smoke passed: ${summary}`);
    console.log(`sanitized result: ${outputPath}`);
    return 0;
  }

  console.error(`live smoke failed: ${summary}`);
  console.error(`sanitized result: ${outputPath}`);
  return 1;
}

main().then((code) => {
  process.exitCode = code;
}).catch((error) => {
  // 兜底：不打印 error.message/stack，避免任何意外响应内容经错误链外泄。
  console.error(`live smoke internal failure (${safeErrorLabel(error)})`);
  process.exitCode = 1;
});
