# M3 本机部署栈 live-model 冒烟（2026-12-27）

> **边界声明**：这是**本机部署栈**的真实模型冒烟（本机 Docker Compose：Postgres / Redis / server / browser-worker + 本机 Vite `5173` 的 `/api` 代理 + server 已配置的 DeepSeek），**不是** CI 自动化、**不是** H2 内存栈、**不是**脚本模型替身，也**不是**团队环境验收。它只说明：2026-12-27 在这台机器的这套本地栈上，临时账号 → 登录 → 项目 → `POST /api/runs` → 轮询终态 → 事件/截图摘要/结果摘要这条真实链路跑通了一次。单个本机样本不能证明多实例并发、长时间稳定性或团队环境的可用性，也不能据此推算 P95 延迟。

## 1. 本次真机运行结果

- 产物：[result.json](result.json)（脱敏摘要；不含原始响应、事件负载、邮箱、密码或 JWT）。
- 运行标识：`c0931e34-a9b6-42f4-a73a-9a504849a7c9`。

| 字段 | 本次实测值 |
| --- | --- |
| `status` / `ok` | `SUCCEEDED` / `true` |
| 退出码 | `0` |
| `stepsUsed` / `maxSteps` | `1` / `4` |
| `tokens`（used / input / cached / output） | `2348` / `2132` / `1280` / `216` |
| `durationMs` | `7769` |
| `--expect-steps` | 未传（`expectSteps: null`，`stepsMatch: null`） |
| `screenshots` | `count: 1`，`steps: [1]` |
| `resultSummary` | `主标题: Example Domain`，`页面标题: Example Domain`，`URL: https://example.com/` |
| `eventsAvailable` | `true` |

事件拉取共 **7 条、6 种类型**（只保留类型计数，不保留 payload）：

| `eventTypes` | 条数 |
| --- | ---: |
| `run.created` | 1 |
| `run.step.start` | 2 |
| `agent.action` | 1 |
| `agent.observe` | 1 |
| `artifact.screenshot` | 1 |
| `run.finished` | 1 |

轮询观察到的状态序列（来自 CLI 脱敏进度日志）：

1. `POST /api/runs` → `202`，初始 `QUEUED`。
2. 轮询：`CREATED` → `QUEUED` → `RUNNING`（step `0/4`，tokens `0`）→ `RUNNING`（step `1/4`，tokens `968`）→ `SUCCEEDED`（step `1/4`，tokens `2348`）。
3. 终态后停止轮询，再读取 run 事件（`afterSeq=0&limit=500` 分页拉取）并汇总截图步号。

注意：`stepsUsed=1` 而 `run.step.start=2`、`agent.action=1`，与历史 3/4 run 的事件形态一致（见第 4 节）。`run.step.start` 次数不要直接等同于 `stepsUsed`。

## 2. 环境、基线与复现命令

| 项 | 值 |
| --- | --- |
| 日期 | 2026-12-27（本机 Asia/Shanghai） |
| 操作系统 / Node | Windows；`D:\nodejs\node.exe`，Node `v24.13.0` |
| 仓库基线 | 分支 `feature/v0.1/zhutao-m3-handoff-c5`，采集时运行时 HEAD `4de8e0e30b0a37971be3031372efc051e6f9b404`；本次新增的脚本、测试和本目录在采集时尚未提交（由主负责人统一提交） |
| 部署栈 | `deploy-server-1`、`deploy-browser-worker-1` Up；`deploy-postgres-1`、`deploy-redis-1` healthy（本机 Docker Compose `deploy`） |
| API 入口 | `http://127.0.0.1:5173/api`（Vite 代理 → 本机 server）；执行时 `GET /api/health` 返回 `status: UP` |
| 模型配置 | 从 `deploy-server-1` 运行时环境确认存在 `DEEPSEEK_MODEL`、`DEEPSEEK_BASE_URL`、`DEEPSEEK_MAX_RETRIES`、`DEEPSEEK_API_KEY`（已配置），provider 为 DeepSeek。此处只记录环境变量名，不记录任何环境变量值；`DEEPSEEK_API_KEY` 只检查是否存在，不读取、不输出其值，CLI 也不需要 API Key |

实跑命令（在仓库根目录执行）：

```powershell
& 'D:\nodejs\node.exe' evidence/m3/scripts/live-smoke.mjs `
  --base-url http://127.0.0.1:5173/api `
  --output evidence/m3/live-model-smoke-20261227/result.json `
  --poll-interval-ms 2000 `
  --timeout-ms 180000
```

本次进程退出码 `0`，脱敏摘要已写入上述 `result.json`。

运行前需要：本机部署栈及 Vite `5173` 已启动；server 已配置可用的真实模型 provider（本次为 DeepSeek）。脚本不读取 `.env`、不读取 `DEEPSEEK_API_KEY`，也不把任何密钥写入文件。脚本会创建**临时用户、项目、run、任务、会话，以及截图/录屏等对象**，**没有自动清理**；如需清理这些新建数据，请按环境的保留/清理流程处理。CLI 支持 `--help` 查看全部参数和 `M3_LIVE_*` 环境变量（同名对应），默认输出在 OS 临时目录（不在仓库内）；只有显式 `--output` 才写入证据目录。

关于 provider 归因：`RunDetail`/run 列表不保存 provider 名称，上表的 DeepSeek 配置来自执行时 server 运行环境；`result.json` 记录的是 run 状态与指标，不把它当作数据库字段。

## 3. 脱敏与脚本测试

**live run 的脱敏边界**

- 每次运行用加密随机数生成临时邮箱与临时密码，仅保存在进程内存并用于注册/登录；不打印、不落盘、不写入本目录。
- JWT 只保存在内存；CLI 只输出阶段、状态、runId、步数/tokens/耗时、事件条数/类型计数等安全诊断。
- HTTP 错误只保留安全错误码和 HTTP 状态；不输出原始响应体、服务端异常消息、上游 URL。`result.json` 是按白名单构造的脱敏摘要（schemaVersion 1，19 个顶层字段），不包含邮箱、密码、token、`projectId`、`taskId`、`sessionId`、`objectKey`、原始事件 payload 或未经裁剪的模型结果文本。
- 本目录**不含**临时账号、密码、JWT、原始响应或原始对象键。

**脚本自动化测试**（仅使用本机回环 mock HTTP 与子进程 spawn，不连接真实模型、Docker 或团队环境）：

```powershell
& 'D:\nodejs\node.exe' --test evidence/m3/scripts/live-smoke.test.mjs
```

结果：**11 个测试全部通过，0 失败**（约 2.1 秒；Node v24.13.0）。覆盖：

- CLI/env 默认值、覆盖优先级、非法参数拒绝（退出码 2、不回显非法值、不写文件）与 `--help`；
- 临时凭据随机性及注册格式约束；
- 脱敏器：敏感键剔除、已知密钥/邮箱/令牌脱敏、深度/键数/数组/字符串长度裁剪；
- 成功路径：`RUNNING` 轮询直至 `SUCCEEDED`、停止轮询、事件汇总、截图步号、退出码 0；
- `--expect-steps` 匹配退出 0、不匹配退出 1；
- `FAILED` / `STOPPED` / `WAITING_CONFIG` 终态退出 1，并保留脱敏的 `errorCode`、事件/截图计数；
- 轮询超时退出 1（`poll-timeout`，不请求事件）；
- 注册 HTTP 500 时退出 1，且 stdout/stderr/结果文件不泄漏 mock 服务端回显的原始响应体、临时邮箱和密码；
- 事件拉取失败不把 `SUCCEEDED` 的 run 误判为失败，回退到 run detail 的截图步号；
- `makeSanitizedResult` 白名单与错误码白名单。

脚本/测试文件：[live-smoke.mjs](../scripts/live-smoke.mjs)、[live-smoke-lib.mjs](../scripts/live-smoke-lib.mjs)、[live-smoke.test.mjs](../scripts/live-smoke.test.mjs)。

## 4. 历史 live run 的 `3/4` 解释

2026-12-26 的历史 live run（runId `d83eeaf2-191d-4cc2-885b-f17fbb85242a`，原始材料只在本地 `.tmp/m3-key-live-smoke-result.json`，**不在仓库中**，也未提交）：

| 字段 | 历史实测值 |
| --- | --- |
| `status` / `ok` | `SUCCEEDED` / `true` |
| `stepsUsed` / `maxSteps` | `3` / `4` |
| `tokens`（used / input / cached / output） | `4465` / `3958` / `1920` / `507` |
| `durationMs` | `9885` |
| `screenshots` | `count: 3`，`steps: [1, 2, 3]` |
| `resultSummary` | 主标题/页面标题 `Example Domain`，`URL: https://example.com/` |
| 事件 | 共 `15` 条：`run.created` 1，`run.step.start` 4，`agent.action` 3，`agent.observe` 3，`artifact.screenshot` 3，`run.finished` 1 |

`3/4` 的含义：**已用 3 个动作步，`maxSteps` 上限为 4，最终 `SUCCEEDED`**。从 15 条事件看，第 1–3 轮各有一次 `run.step.start → agent.action → agent.observe → artifact.screenshot`；第 4 轮只看到一次 `run.step.start` 与最后的 `run.finished` 收口，**没有第 4 个 `agent.action`**。所以这里的 `3/4` 不是「第 4 步失败」，而是收口轮产生了额外一次 `run.step.start` 事件、`stepsUsed` 仍只计 3 个动作步。本次 2026-12-27 的 `1/4`（`run.step.start=2`、`agent.action=1`）呈现同类计数形态。

原始历史材料不进入仓库；请不要把 `.tmp` 原始文件或其账号/会话字段复制到证据里。本目录只保留脱敏后的说明与本次摘要。

## 5. 结论与局限

- 已实际执行并通过：本机部署栈的一次 live-model run 达到 `SUCCEEDED`，退出码 0，脱敏摘要已落盘。
- 单次运行、单个本机实例，`durationMs=7769` 仅是该样本的端到端耗时，**不能**用作 P95 或容量结论；未做并发、故障注入、长稳或团队环境验证。
- 该 live run 会留下临时用户/项目/run/会话/截图对象（无自动清理）；这与历史 `.tmp` 数据一样属于本地环境数据，不是本次提交内容。
- 脚本自动化测试全部走 mock，证明的是 CLI 契约与脱敏行为，不替代真实模型/浏览器链路；真实链路证据仅来自上文列出的本机实跑。
