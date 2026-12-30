# M3 补充审查修复与复测

2026-12-30 · 朱涛 · 本地分支 `feature/v0.1/zhutao-m3-handoff-c5`，基线 `7575c15` 加工作区改动。本文补充[之前的联调记录](../reliability-20261230/README.md)，统计只取本轮最后一次完整执行。

## 五项修复

| 问题 | 修复与验收 |
| --- | --- |
| 敏感输入进入模型消息和事件 | [Worker](../../../apps/browser-worker/src/main/java/com/minibrowser/worker/service/PageProbe.java) 在页面内去掉识别出的敏感值，普通空输入保留空串。M3 在节点映射、截图推理、动作历史和事件读写处再做过滤。H2 用例验证真实输入参数仍交给浏览器客户端，新动作的输入文本不落事件，旧动作的原文和截断预览不在查询结果中返回。 |
| 模型迟到仍能执行或成功 | [运行循环](../../../apps/server/src/main/java/com/minibrowser/server/m3/run/RunExecutor.java) 在模型返回、动作分派等位置复查时限，数据库只在运行中且未过期时允许更新成功状态。迟到的 `finish`、`click`、`ask_human` 均不能继续操作或打开确认，终态为 `FAILED / LIMIT_TIME`。 |
| 已停止的排队任务仍占名额 | 调度器收到取消后移除待执行任务。重复取消不多释放容量，已开始的任务由执行线程退出时释放名额。[调度器回归](../../../apps/server/src/test/java/com/minibrowser/server/m3/run/RunSchedulerRejectionTest.java)也覆盖投递失败与停机。 |
| 必须人工处理时仍可批准 | [审批页](../../../apps/web/src/views/M3/ApprovalView.vue) 保留“我来操作”和“驳回并说明理由”。后端在交权前和事务内复核当前确认事件。直接请求批准只能接管的事件返回 409，确认序号保持不变。旧版阻塞弹窗、截断及序列化失败的确认事件也受保护。 |
| 运行锁随任务数持续增加 | 注册表、控制服务、事件写入器分别使用独立的 1,024 个分段锁。用 [10 万个 ID](../../../apps/server/src/test/java/com/minibrowser/server/m3/run/RunLockCapacityTest.java) 检查锁对象数有上限、同 ID 的锁身份稳定。不同 ID 命中同一把锁时会串行执行。 |

## 复测结果

- Maven `package` 通过。Server 526 项，含 M3 的 23 个测试类共 301 项。Worker 26 项。合计 552 项，失败、错误、跳过均为 0。[运行证据测试](../../../apps/server/src/test/java/com/minibrowser/server/m3/run/M3RunEvidenceTest.java) 44 项，[控制服务测试](../../../apps/server/src/test/java/com/minibrowser/server/m3/service/ControlServiceTest.java) 71 项。
- Web 测试 69 项通过。6 条契约、54 个操作的校验、Vue 类型检查和生产构建均通过。Vite 提示主 JS 约 1,393 kB，超过 500 kB 提示阈值。
- [审批交互检查](checks.json) 使用真实无头 Chrome 和模拟接口。[390 像素深色](manual-only-390.png) 与 [1280 像素浅色](manual-only-1280.png) 均无批准入口，接管可用。普通审批与驳回可提交，过期请求和切换项目后的写入均为 0。图中无证据截图是此用例的设定。
- [人工接管与脱敏](privacy.json) 使用本机真实 Server、Worker、Chrome、Redis 和 H2，模型由本地脚本替代。运行时接管使用带显式 textbox 角色的密码框，确认时接管仅用带 `autocomplete="one-time-code"` 的普通 Code 输入框。每个页面观察到 3 次含公开对照值的模型请求，敏感测试标记和私密页图片均为 0。两次均完成点击、输入、交还、读回。点击到画布可操作分别为 509 和 418 ms，样本量仅为 2。
- [普通页面与回放](normal.json) 收到 8 次 JPEG 输入，正常任务与普通人工审批任务均成功。正常任务有 3 张步骤截图和 11 帧回放，导航、等待、抽取跳转到对应帧的偏差分别为 209、44、71 ms。
- [案例、接管、工作流与 C5](week3.json) 三个任务均成功，回放就绪。并发接管返回 202 和 409，跨项目访问被拒绝。本机测试档案在第二步跳至登录页后按预期返回 `FAILED / LOGIN_REQUIRED`，档案变为 `EXPIRED`，保留 3 张证据截图。

### 原复现条件下的前后对照

独立 H2 验证进程使用实际调度器及运行服务，M2 和模型调用使用替身。执行槽 1 个，排队位 2 个。首次截止扫描推迟至 60 秒，测试任务剩余时限约 1.5 秒，模型约 2.4 秒后返回。下表的时间是终态写入相对于截止时间的差值。

| 检查 | 修复前 | 修复后 |
| --- | --- | --- |
| 停止队尾任务后立即查询 | 排队 2，可用 0，替补请求 429 | 排队 1，可用 1，替补请求受理 |
| 扫描前返回迟到的 finish | 超期 1,009 ms，误报成功 | 超期 1,031 ms，失败并标记 LIMIT_TIME |

## 本地复跑

从仓库根目录执行。需要 Java 17、Node、redis-server、Worker 匹配的 Chromium、本机 Chrome 和可解析的 playwright-core。可用 `NODE_PATH` 指向已有依赖。UI 脚本使用 `UI_BROWSER` 与 `M3_UI_BROWSER` 指定浏览器。本机 Maven 测试 JVM 预加载缓存中的 Byte Buddy Agent 1.14.19。以下联调使用默认临时 H2，运行前确保未设置 `M3_SMOKE_PG_SCHEMA`。

```powershell
.\mvnw.cmd -B -ntp package
npm.cmd --prefix apps/web test
npm.cmd run check
$env:UI_EVIDENCE = Join-Path $env:TEMP ('m3-ui-' + [guid]::NewGuid())
node.exe evidence/m3/scripts/ui-decision-replay.cjs
$env:M3_HANDOFF_ROUNDS = '1'
node.exe evidence/m3/scripts/replay-smoke.mjs --handoff --privacy
node.exe evidence/m3/scripts/replay-smoke.mjs --ui --vision --pending-replay
node.exe evidence/m3/scripts/replay-smoke.mjs --week3 --c5
```

## 验收边界

本轮只用本机合成页面、测试字段与模型替身。脱敏针对已识别的表单字段和动作参数，无法保证任意网页正文或本机证据图都不含隐私。历史事件查询会过滤旧输入，未改写存量数据库。超时保护会丢弃迟到结果，已发出的网络请求可能仍会返回。团队部署、授权账号的真实登录与失效恢复、两名非开发人员的首次任务计时仍待验收。
