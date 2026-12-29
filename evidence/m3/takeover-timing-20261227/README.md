# M3 接管耗时观测：本机单次基线（2026-12-27）

## 1. 结论与边界

- 本次为 M3 接管耗时补上可复跑的观测字段，并在**本机隔离环境**跑通 `replay-smoke.mjs --handoff`。
- 成功基线每模式 **1 次**，共 2 次人工接管入口样本：`running` 与 `confirmation` 均返回 HTTP **202**，最终状态均为 `SUCCEEDED`。
- 原有 handoff 断言全部保留：等待 `WAITING_HUMAN`、点击/输入并确认远端收到完整 marker（`/typed`）、归还后 Agent 重读标题、`controlVersion` 加 1、`human.takeover`/`human.return` 事件顺序、截图与失败请求为空。
- **限制：仅本机每模式 1 个样本，不构成 P95、方差或稳定性结论，也不代表团队环境达标。** 团队环境（M2 共享环境）批量验收尚未执行。

## 2. 改动文件

- `evidence/m3/scripts/ui-smoke.mjs`
  - `testHandoff` 增加计时点、监听 `POST /takeover` 响应、记录 fixture 首次输入确认时间，并在 handoff 结果新增 `timings`。
  - 兼容当前顶栏 UI 的选择器调整（仅测试脚本，不改业务代码）：当前 HEAD 的顶栏 `ControlBar` 将 running 入口文案改为“接管浏览器”（旧版“接管”），确认入口“去确认”位于 `.control-actions`（旧版在 `.banner-actions`）。脚本按按钮角色兼容两种文案/布局。
- `evidence/m3/scripts/replay-smoke.mjs`
  - fixture 新增 `POST /input-first`（204），在收到首个输入信号时以同进程 `performance.now()` 记录 `state.firstInputAckAt`。
  - fixture 测试页在保留原有 `field.oninput` 行为（更新标题；仅在完整 marker 时 `fetch('/typed')`）的同时，在首次 `input` 事件发送一次 `/input-first`。
  - `prepareHandoff` 初始化 `firstInputAckAt: null`。
- 新建 `evidence/m3/takeover-timing-20261227/`：本 README、`handoff-baseline.json`、`handoff-running.png`、`handoff-confirmation.png`。

未改动 `live-smoke*`、业务代码、契约、外部 docs、`agent.md`；未执行 `git add/commit/push`。

## 3. 运行环境

| 项 | 本次实际环境 |
| --- | --- |
| 操作系统 | Windows 11 家庭版 中文版 10.0.26200，build 26200 |
| 仓库 / 提交 | `D:\browser-use-agent\mini-browser-use-agent`，分支 `feature/v0.1/zhutao-m3-handoff-c5`，HEAD `4de8e0e30b0a37971be3031372efc051e6f9b404` |
| Node | v24.13.0（`D:\nodejs\node.exe`） |
| UI 浏览器 | 本机无头 Chrome 159.0.8154.113（`M3_UI_BROWSER=C:\Program Files\Google\Chrome\Application\chrome.exe`） |
| UI 自动化 | `playwright-core` 1.48.0，位于仓库外临时依赖 `.tmp\m3-w3-ui\node_modules`，经 `NODE_PATH` 加载 |
| Worker 浏览器 | Worker 的 Java Playwright 经 `PLAYWRIGHT_BROWSERS_PATH` 使用本机 Chrome 应用文件的独立临时副本 `.tmp\m3-timing-browser\chromium-1140\chrome-win`（含 `INSTALLATION_COMPLETE` 标记），并设置 `PLAYWRIGHT_SKIP_VALIDATE_HOST_REQUIREMENTS=1` 跳过旧版 Playwright 的宿主依赖检查；未修改系统 Chrome 或 Docker 服务 |
| 服务端 / Worker | Java 17.0.12（`D:\java jdk\java17\bin\java.exe`）；使用仓库已有构建产物 `apps/server/target/server-0.1.0-SNAPSHOT.jar`、`apps/browser-worker/target/browser-worker-0.1.0-SNAPSHOT.jar`（2026-12-27 17:00 构建），本次未重新打包 |
| 前端 | Vite preview 使用仓库已有 `apps/web/dist`（2026-12-27 22:47:24 构建），本次未重新构建 |
| 数据库 | 脚本默认的临时 H2；未设置 `M3_SMOKE_PG_SCHEMA`，未使用 PostgreSQL |
| Redis | 本机 Redis 8.6.2（`D:\Redis8.6.2\Redis-8.6.2-Windows-x64-msys2-with-Service\redis-server.exe`），脚本自起临时实例/随机端口 |
| 网络与模型 | 脚本自起随机端口 H2 + 本地 fixture；模型为 `local scripted decisions`（fixture `/chat/completions` 替身），无真实模型、无线上账号、无外网业务依赖 |

说明：`.tmp` 下的 Chrome 副本、日志等仅为本机运行准备，不属于提交交付物，基线完成后已清理。

## 4. 复跑命令

在 PowerShell 中从仓库根执行（环境变量只列出本次实际设置项，不涉及任何密钥；脚本内部生成的临时认证材料不落盘到证据目录）：

```powershell
$env:PATH = 'D:\java jdk\java17\bin;D:\Redis8.6.2\Redis-8.6.2-Windows-x64-msys2-with-Service;' + $env:PATH
$env:JAVA_HOME = 'D:\java jdk\java17'
$env:NODE_PATH = 'D:\browser-use-agent\.tmp\m3-w3-ui\node_modules'
$env:M3_UI_BROWSER = 'C:\Program Files\Google\Chrome\Application\chrome.exe'
$env:M3_UI_OUTPUT = 'D:\browser-use-agent\mini-browser-use-agent\evidence\m3\takeover-timing-20261227'
$env:PLAYWRIGHT_BROWSERS_PATH = 'D:\browser-use-agent\.tmp\m3-timing-browser'
$env:PLAYWRIGHT_SKIP_VALIDATE_HOST_REQUIREMENTS = '1'
Set-Location 'D:\browser-use-agent\mini-browser-use-agent'
D:\nodejs\node.exe evidence\m3\scripts\replay-smoke.mjs --handoff
```

- 复跑 Worker 部分前，需要按第 3 节准备 `PLAYWRIGHT_BROWSERS_PATH` 下的 `chromium-1140\chrome-win` 临时 Chrome 副本及 `INSTALLATION_COMPLETE` 标记；本次是从本机 Chrome 安装目录复制整个 Application 目录。
- 脚本退出码为 0，stdout 为纯 JSON，stderr 为空；本次 PowerShell 捕获的原始 stdout 为 UTF-16LE，保存为 `handoff-baseline.json` 时仅转为 UTF-8（无 BOM，CRLF），JSON 内容与成功输出一致。
- `handoff-baseline.json` 为脚本完整输出：`startedAt`、`model`、`cases`、`ui.handoffs`、`finishedAt`。两个 handoff 的旧字段（`mode`、`runId`、`status`、`inputReceived`、`reread`、`versions`、`screenshots`）均保留，并新增 `timings`。

## 5. 计时口径

所有相对耗时均在同一 Node 进程内用全局 `performance.now()` 单调时钟计算，最后用 `Math.round` 取整毫秒；fixture 回调与 `testHandoff` 共用同一时钟源，无需跨进程时钟对齐。`timings.measuredAt` 记录该模式 t0 之前一刻的墙上时间（UTC ISO 8601）；`timings.mode` 标明入口。

**t0**：`ui-smoke.mjs` 调用 `takeoverButton.click()` 之前一刻。

| 模式 | t0 对应点击 |
| --- | --- |
| `running` | 任务详情顶栏的“接管浏览器”（旧 UI 文案“接管”） |
| `confirmation` | 先点“去确认”进入确认页，再点“我来操作”；t0 只从“我来操作”点击前开始，不包含“去确认” |

| 字段 | 起点 → 终点 | 口径与注意点 |
| --- | --- | --- |
| `clickToHttpMs` | t0 → 点击触发的 `POST .../takeover` 响应被 Playwright `waitForResponse` 收到并在 `.then` 中记录时刻 | 包含 Playwright 点击定位/可操作性等待与事件派发、浏览器发请求及服务端响应；不是纯服务端处理耗时 |
| `takeoverHttpStatus` | 上述匹配到的响应状态码 | 本次两模式均为 `202`；代码不在此处按状态断言，任何非预期响应仍由原有等待/断言拦截 |
| `clickToOperableMs` | t0 → 原有 `canvas.waitFor()` 在 `.session-stage canvas.is-interactive` 上返回（默认 `visible`） | “可操作”指画布在页面上可见且带 `.is-interactive`：前端该 class 绑定 `inputEnabled`（WebSocket 已连接 + 已收到帧 + 控制方为 HUMAN）。这不等同于视觉上“可见”一个死画布；但该点本身不证明输入被接受，真正可操作性由后续画布点击、键盘输入与重读断言验证。口径限制：当前脚本先 `await takeoverResponse` 再调用 `canvas.waitFor()`，因此该值是串行自动化的上界，可能高估画布实际变为可操作的时刻 |
| `clickToFirstInputAckMs` | t0 → fixture HTTP 服务器收到页面首次输入事件发出的 `POST /input-first` 并在处理函数中记录 `state.firstInputAckAt` | “远端确认首次输入”= 测试 fixture 收到首个输入信号并回 204；不是浏览器绘制、WebSocket 回传或后端事件落库时间。包含 t0→可操作、Playwright 对画布的坐标点击、首键派发与页面 fetch 到达本地 fixture。实现中还含 `request(path)`、`boundingBox` 等前置自动化开销，是整条自动化流程的上界而非单独网络/服务端耗时 |
| `typingToFirstInputAckMs` | `typingStartedAt`（调用 `ui.keyboard.type(state.marker, { delay: 90 })` 之前一刻）→ 同一个 `state.firstInputAckAt` | 包含 Playwright 首次按键的协议/事件派发与 `/input-first` 到达 fixture 的时间；不是纯网络 RTT，也不是打完整串 marker 的耗时 |
| `returnClickToSessionDetachedMs` | 点击“归还控制”之前一刻 → `.session-stage` 被 `waitFor({ state: 'detached' })` 确认从 DOM 移除 | 包含点击派发、`POST .../return`、任务详情刷新与人工画布组件卸载；不是纯归还 API 耗时 |

fixture 行为说明：

- 测试页原有 `field.oninput` 仍更新 `document.title = field.value`，且**仅当完整 marker 匹配**时 `fetch('/typed')`；原有 `/typed` 确认流程未改。
- 新增逻辑仅是在首次 `input` 事件设置一次性标记并 `fetch('/input-first', { method: 'POST' })`；服务端对首个请求记录 `firstInputAckAt` 并返回 204，不改变输入值、标题或现有断言语义。`/input-first` 为 2xx，不会进入既有的失败请求列表。
- 在原有 `state.typed` 断言之后，最多再等 20×50ms 让首个输入信号到达，并新增一条埋点有效性断言 `typeof state.firstInputAckAt === 'number'`；它不是原有断言之外的业务语义断言。
- `timings` 每个字段均为明确值：整数毫秒（取整）或字符串/数字状态，无 `undefined`；本次输出已验证。

## 6. 本次实测数字

脚本运行（UTC）：`startedAt=2026-12-27T15:42:09.523Z`，`finishedAt=2026-12-27T15:42:58.809Z`，即本地 +08:00 的 23:42:09–23:42:58，脚本总耗时约 49.3 s（含注册、启动两个 Java 进程、两次接管流程等，不等于接管耗时）。

| 模式 | measuredAt（UTC） | clickToHttpMs | takeoverHttpStatus | clickToOperableMs | clickToFirstInputAckMs | typingToFirstInputAckMs | returnClickToSessionDetachedMs |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `running` | 2026-12-27T15:42:40.239Z | 116 | 202 | 335 | 634 | 222 | 145 |
| `confirmation` | 2026-12-27T15:42:52.476Z | 403 | 202 | 616 | 899 | 217 | 132 |

各模式的原断言结果与附带证据：

| 模式 | 最终状态 | inputReceived | reread | controlVersion（接管后→归还完成后） | 截图数 | 截图 |
| --- | --- | --- | --- | --- | ---: | --- |
| `running` | `SUCCEEDED` | `true` | `true` | `[1, 2]` | 2 | `handoff-running.png`（1536×1050） |
| `confirmation` | `SUCCEEDED` | `true` | `true` | `[1, 2]` | 3 | `handoff-confirmation.png`（1536×1050） |

截图是脚本在输入完整 marker 后、点击归还前由 `capture` 生成，画面可见人工接管中状态、输入框中的随机 marker 与右侧步骤。

**如何解读与不能解读什么：**

- 本地本样本中，两模式的 `clickToFirstInputAckMs` 分别为 634 ms / 899 ms，`clickToOperableMs` 为 335 ms / 616 ms；这些数字仅描述本次本地观察，不用于宣称团队环境 ≤2 s 已达标。
- 每模式样本数 n=1，无法估计 P50/P95、标准差、冷热启动差异或尾部延迟；脚本运行期间未控制本机其他进程负载。
- 各耗时包含 Playwright 自动化调度开销（如点击可操作性检查、首键派发）和本地临时 H2/Redis/fixture 的组合，不能直接外推为团队网络/生产部署或纯服务端耗时。
- `confirmation` 的 `clickToHttpMs` 403 ms 高于 `running` 的 116 ms，但仅各 1 个样本，不能据此判断两入口存在稳定差异。
- 本次成功基线没有重跑多次，未观察到成功样本间的抖动幅度；不对稳定性作结论。

## 7. 验证命令、失败与修正记录

已执行的校验：

- `D:\nodejs\node.exe --check evidence/m3/scripts/ui-smoke.mjs`：退出码 0。
- `D:\nodejs\node.exe --check evidence/m3/scripts/replay-smoke.mjs`：退出码 0。
- `git diff --check`：退出码 0。
- `D:\nodejs\node.exe evidence/m3/scripts/replay-smoke.mjs --handoff`：最终成功运行退出码 0，耗时约 50 s（命令计时）/49.3 s（脚本 `startedAt`→`finishedAt`）；stderr 为空；stdout 2,968 字节（UTF-16LE 捕获），转 UTF-8 后 1,483 字节。
- 对 `handoff-baseline.json` 用 Node 重新 `JSON.parse` 并校验：两模式各一条、旧字段/断言结果完整、`timings` 各数值为整数毫秒且顺序合理（`clickToHttpMs ≤ clickToOperableMs ≤ clickToFirstInputAckMs`）、无 `undefined`。

首次运行失败（如实记录，不属于耗时基线样本）：

- 时间：2026-12-27 23:39 本地（约 57.5 s 后退出），退出码 1，stdout 空。
- 报错：`locator.click: Timeout 20000ms exceeded. ... waiting for getByRole('button', { name: '接管', exact: true })`（`ui-smoke.mjs` 中 running 入口点击）。
- 原因：HEAD `4de8e0e` 的全站 UI 调整后，任务详情顶栏按钮文案为“接管浏览器”，且确认入口“去确认”从 `.banner-actions` 移到顶栏 `.control-actions`；旧脚本选择器过时。不是计时逻辑或原断言失败，也不是服务/浏览器启动失败。
- 修正：在允许修改的 `ui-smoke.mjs` 内按角色改为匹配 `/^接管(?:浏览器)?$/` 并全局精确匹配“去确认”，不触碰业务 UI。随后 23:42 的运行成功。首次失败自动生成的 `failure.png` 已移除，证据目录只保留成功基线的截图与 JSON。

## 8. 未完成项

- **团队环境批量验证未完成**：需 M2 提供共享环境后，在团队环境重复运行同一 `--handoff` 观测并记录样本数、分布/P95、失败率及环境配置；本地单样本不能替代，也不能声称 ≤2 s 达标。
- 更细的纯网络/服务端拆分（如浏览器 `PerformanceResourceTiming`、服务端处理时间）与更长样本的稳定性评估未纳入本次最小埋点。
