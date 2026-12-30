# M3 可靠性与联调测试记录

2026-12-30 · 朱涛 · 本机工作分支 `feature/v0.1/zhutao-m3-handoff-c5` · 基线 `7575c15` 加工作区改动

**本机验证通过。** 覆盖新建任务、执行、实时画面、接管、确认、截图、回放、工作流调用及登录态失效。服务端与 Worker 使用本机实际构建，浏览器运行 Chrome，模型与目标站点使用本机测试服务。首页尺寸测试使用模拟 API。未连接团队部署或外部模型。

## 1. 审查问题与处理结果

| 场景 | 本次行为 | 如何复核 |
| --- | --- | --- |
| 归还、批准或驳回时会话丢失 | 明确的 `404 session-not-found` 或探测到已回收，写入 `SESSION_EXPIRED`。上游会话失败写入 `SESSION_LOST`。接口返回 409 提示重新发起，终态与失败事件只写一次 | [控制服务测试](../../../apps/server/src/test/java/com/minibrowser/server/m3/service/ControlServiceTest.java)及[运行证据测试](../../../apps/server/src/test/java/com/minibrowser/server/m3/run/M3RunEvidenceTest.java) |
| 断线后 M2 已归还 | M2 对同持有人已有幂等处理。另对版本冲突读回快照，仅接受 READY、AGENT 且版本恰好前进一次。需要用户明确归还或提交已核对的决定，断线不会自动批准 | 接管、版本跳变、旧确认序号和停止竞态回归 |
| 创建会话响应丢失 | 结果不明时只查询关联会话并提示核对。关联 ID 缺少唯一性保证，不自动接管或停止可疑会话。明确 `503 worker-unavailable` 最多重发一次，容量退避受任务截止时间限制 | [M2 客户端测试](../../../apps/server/src/test/java/com/minibrowser/server/m3/client/HttpSessionClientTest.java)、运行证据测试 |
| 队列与模型限流 | 队列满时请求在建任务前被拒绝。已落库但无法投递时记录失败并移除运行凭据。模型请求按实例限流，重试也计数，超额标记 `MODEL_THROTTLED`。支持 `Retry-After` 秒数和 HTTP 日期 | [调度测试](../../../apps/server/src/test/java/com/minibrowser/server/m3/run/RunSchedulerRejectionTest.java)、[滑动窗口测试](../../../apps/server/src/test/java/com/minibrowser/server/m3/agent/ModelRequestWindowTest.java) |
| 模型长时间思考 | 按已完成步数保存决策截图，事件携带 `captureReason=decision`，不增加动作数。等待人工时不主动续期。原审批页已有 300 秒建议倒计时，不自动批准 | 同步验证计时器取消、重复截图、缺步和登录失效终态帧 |
| 首页首次操作 | 将原折叠输入改为直接可见的目标框，支持展开案例、修改参数、预览目标并带入创建页。未填必填参数时禁用使用按钮 | [桌面](home-1366.png) · [390 深色](params-390.png) · [320 浅色](params-320.png) · [尺寸记录](quick-create.json) |
| 风险点击、抽取与图片 | 对可识别的付款、删除等中英文点击增加一次性确认，结合页面、动作、序号与控制版本核对。支持页面或节点的扁平对象抽取和可选 JPEG 输入 | [识别规则](../../../apps/server/src/main/java/com/minibrowser/server/m3/agent/SensitiveAction.java) · [抽取测试](../../../apps/server/src/test/java/com/minibrowser/server/m3/agent/ObservationExtractorTest.java) · [图像测试](../../../apps/server/src/test/java/com/minibrowser/server/m3/client/ObservationImageTest.java) |

## 2. 人工接管

[24 条原始记录](handoff.json) · [修复前等待首帧](before-no-frame.png) · [运行中接管](handoff-running.png) · [确认页接管](handoff-confirmation.png)

| 入口 | 成功 | P50 | P95 | 最大值 | 超过 2 秒 | 首次输入回执 P95 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 模型思考中 | 12/12 | 314 ms | 534 ms | 534 ms | 0 | 864 ms |
| 等待确认 | 12/12 | 320 ms | 509 ms | 509 ms | 0 | 729 ms |
| 合计 | 24/24 | 320 ms | 532 ms | 534 ms | 0 | 775 ms |

同一台机器串行交替执行，按每组 4 次控制模型调用频率。用单调时钟从点击前计至可交互画布出现，分位数取升序第 `ceil(N × p)` 个样本。每次还要在远程页面点击并输入随机标记，归还后由 Agent 读回，校验控制版本 1 → 2 和唯一一对接管、归还事件。输入回执从同一次点击计至测试站点收到首次输入，不能据此推算画面传输延迟。

- 首批完成 4 次后，第 5 次等待可交互画布超出 20 秒。旧订阅注销会移除同会话的整个连接集合。现已按会话原子注册、注销，只有集合为空时才删除。见 [M2 回归](../../../apps/server/src/test/java/com/minibrowser/server/m2/ws/WsConnectionRegistryHandoffTest.java)。
- 第二批完成 17 次后，预览页面访问第 18 条任务时返回 404。当时有并发构建，尚未单独证实因果。最终批次使用独立的前端构建副本。两次中断均单独记录，未拼入完整批次。
- 随后调整了终态回放等待和决策截图标记。24 次数据来自调整前的接管修复版，[最终打包后再测](handoff-recheck.json)的两次接管分别为 577 ms、486 ms，均读回输入，独立于上述批次。

## 3. 本机数据库与 C5

在本机 Docker 的 `deploy-postgres-1` 中创建两套独立测试 schema。使用本机临时 Redis、独立对象目录、随机服务端口和测试项目。未使用 public 业务表。每轮先检查 API，再按本轮 runId 执行[只读 SQL](../scripts/check-run-evidence.sql)。

| 样本 | 正常间隔，动作 / 截图 | 慢决策，动作 / 截图 | 预期与实际 |
| --- | ---: | ---: | --- |
| 选案例 | 2 / 2 | 2 / 3 | SUCCEEDED，第二轮额外图对应第 1 步 |
| 手动目标，导航中并发接管 | 3 / 3 | 3 / 3 | SUCCEEDED，仅一个接管者成功。另一个请求按预期返回 409 |
| 工作流调用与档案复用 | 2 / 2 | 2 / 2 | SUCCEEDED，读回本机测试页的主题偏好 |
| 登录态失效 | 2 / 3 | 2 / 3 | 预期 FAILED，第 2 步收到 LOGIN_REQUIRED，档案由 VALID 变为 EXPIRED |

- [常规运行](postgres.json)与[数据库结果](pg-evidence.txt)共 10 对截图。另有[隔离 H2 对照](case-profile.json)。未登录请求返回 401，缺项目和跨项目读写均返回 403。空档案 verify 为 UNKNOWN，提交被拒绝。
- [最新构建慢决策运行](postgres-slow.json)与[数据库结果](pg-slow-evidence.txt)共 11 对。测试时将决策截图间隔缩至 2 秒，让第一次抽取的模型响应等待 3 秒。案例的 seq 8、13 为动作帧，seq 10 为决策帧。两个批次均为 4/4 MATCHED。7 个常规成功动作的回放偏差最大 522 ms，第二批最大 515 ms。
- 输出前八列依次为运行 ID、状态、动作数、截图事件数、产物数、错配数、动作覆盖步数、判定。观测行依次为运行 ID、档案版本、第几步、观测结果。所有成功任务均通过内容接口检查 JPEG，两个失效任务核对了事件和产物配对。
- 复用测试仅使用测试页的 localStorage 偏好和登录提示。未采集实际账号或 Cookie。团队环境中历史 56 个运行没有截图的原因仍待同库排查。

## 4. 浏览器、回放与截图推理

[浏览器记录](replay.json) · [结果](evidence.png) · [确认](approval.png) · [回放](replay.png) · [证据详情](replay-detail.png)

- 首页测试采用 1366×768 浅色、390×844 深色、320×740 浅色三组视口。图书数量由 3 改为 7 后预览和创建页一致，自由输入的目标能带入下一页。三组均无整页横向溢出。
- 实际前后端联调包含 5 个案例。任务完成导航、等待、抽取 3 步，画面可读，3 张截图均可打开。回放 10 帧，三个动作对应帧偏差为 165、21、513 ms。另一条手动任务的确认请求 seq 9 绑定截图 seq 8，提交后成功结束。
- 曾出现任务先结束而录像尚未完成，以及顶层 RECORDING 直接跳转。此轮脚本实际等待了两轮才拿到完整录像，再模拟首次查回放仍在录制。M3 在终态下限次重查，超时则提示先看截图，运行中不阻塞实时回放。1980×1110 视口中侧栏展开、折叠、再展开，返回链接均可点击，页面宽度没有溢出。初次整页截图曾出现左侧遮挡，改用固定视口和详情分别取图，实测未重现持续遮挡。
- 本机模型替身收到 8 个含 JPEG 和文字的请求，未收到媒体签名参数。这里只验证传输格式和取图流程，未评估外部模型对图像的理解质量。

## 5. 配置与适用范围

| 变量 | 默认值 | 影响 |
| --- | --- | --- |
| `M3_MODEL_REQUESTS_PER_MINUTE` | 25 | 单实例 60 秒滑动窗口，含重试。多实例部署需另核对供应商总额度 |
| `M3_DECISION_SNAPSHOT_INTERVAL_MS` | 300000 | 模型思考期间的截图间隔，程序限制在 1000 至 300000 毫秒。测试缩短间隔不影响部署默认值 |
| `M3_MODEL_VISION_ENABLED` | false | 仅经明确配置后才允许未绑定 Profile 的任务发送页面图片。图片仍可能带有隐私信息，启用前核对数据许可和模型能力 |

图像只从配置的 M2 获取，要求当前会话匹配、JPEG 且不超过 1 MiB。对弹窗、截断节点和识别到密码或验证码等情况跳过图片，获取失败退回文本。敏感动作规则依赖当前页面可见语义，无法保证覆盖无标签、纯坐标或多步组合操作。演示应使用无真实支付或删除后果的测试站点。抽取仅接受已实现的扁平字段、类型和必填约束，复杂嵌套 schema 仍未支持。

## 6. 自动化检查与复跑

[测试及构建摘要](suite-summary.txt)包含 Maven、前端测试和构建输出节选。Server 510 项（含 M3 285 项）、Worker 26 项，失败、错误和跳过均为 0。前端 68 项通过，类型检查和 Vite 生产构建通过，主 JS 约 1,392 kB，仍有分块超过 500 kB 的提示。只读 SQL 的 23 个合成用例通过。契约检查覆盖 6 条契约、54 个操作、95 个 schema、34 个错误码、21 个事件码。Docker Compose 使用示例配置和临时占位值做了静态校验。

在仓库根目录使用 PowerShell。需要 Java 17、Node、redis-server、Worker 对应的 Chromium，以及 UI 脚本可解析的 playwright-core。可用 `M3_UI_BROWSER` 和 `MINI_BROWSER` 指定本机 Chrome，用 `NODE_PATH` 指向已有 playwright-core 的 node_modules。此机 Maven 测试 JVM 显式加载了本机缓存的 byte-buddy-agent 1.14.19。

```powershell
.\mvnw.cmd -B -ntp package
npm.cmd --prefix apps/web test
npm.cmd run check
node.exe --test evidence/m3/scripts/check-run-evidence.test.mjs
node.exe evidence/m3/scripts/quick-create-smoke.mjs
node.exe evidence/m3/scripts/replay-smoke.mjs --week3 --c5
node.exe evidence/m3/scripts/replay-smoke.mjs --week3 --c5 --slow-decision
$check = Join-Path (Get-Location) ('apps/server/target/m3-verify-' + [guid]::NewGuid())
New-Item -ItemType Directory -Path $check
$env:M3_UI_DIST = Join-Path $check 'web'
Copy-Item -LiteralPath apps/web/dist -Destination $env:M3_UI_DIST -Recurse
$env:M3_UI_OUTPUT = Join-Path $check 'replay'
node.exe evidence/m3/scripts/replay-smoke.mjs --ui --vision --pending-replay
$env:M3_UI_OUTPUT = Join-Path $check 'handoff'
$env:M3_HANDOFF_ROUNDS = '12'
node.exe evidence/m3/scripts/replay-smoke.mjs --handoff
```

联调脚本默认用临时 H2。只读 SQL 测试默认使用本机 Docker 的 deploy-postgres-1。[PostgreSQL 复跑说明](../integration-20261226/README.md#队友复测)列出单条运行的核对方法。执行 `--week3 --c5` 两轮时，每次使用一个新建的空测试 schema，仅在对应进程配置 `M3_SMOKE_PG_SCHEMA`、`M3_SMOKE_PG_PASSWORD`，不要指向业务表。脚本的 `--vision` 仅开启本机模型替身。请勿分享密码、登录态、媒体签名地址或未筛选日志。

## 7. 1 月 5 日演示与验收

**三分钟主链**　前 30 秒从首页选择“读取网页标题”，检查目标、地址与项目。接下来 60 秒提交任务，观察实时画面和动作事件。再用 60 秒核对结果与截图，进入回放并按步骤定位。最后 30 秒展示截图与事件的对应关系。若模型限流，停止反复提交，展示已完成的示例任务并说明时间与环境。录像暂未就绪时先看证据截图，稍后重试。

**一分钟接管**　准备可输入的测试页，先让 Agent 打开页面。点击接管，看到可操作画布后输入唯一标记并归还。展示读回结果与时间线中的接管、归还事件。若等待首帧超时，记下运行 ID 并停止该样本，使用本地记录回顾。遇到登录过期应重新登录并验证档案。

**仍待团队验收**

- [ ] M2、M3、M4 在同一版部署复跑接管和截图，另测画面延迟 P95、长动作与多标签并发。按历史异常运行 ID 查同一环境的截图事件和文件。
- [ ] M6 在授权测试账号上完成真实登录、保存、verify、跨浏览器复用、过期和重新登录。只记录步骤、观测结果及必要的运行 ID。
- [ ] 两名非开发人员独立完成首次任务。每人记录开始、结束、是否在 10 分钟内完成、是否求助、卡点和结果。录制演示前确认测试页面无敏感内容。

| 体验者 | 起止时间 | 用时 | 是否独立完成 | 卡点及结果 |
| --- | --- | --- | --- | --- |
| A | 待测 | — | — | — |
| B | 待测 | — | — | — |
