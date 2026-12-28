# M3 增量修复与测试记录

朱涛 · 2026-12-27 · PR #76 的 `fdea853` 加本地修复。Windows、Java 17、Node 24、无头 Chrome 159、本机 Redis、Docker PostgreSQL 和隔离 H2。浏览器、Server、Worker 与 M6 使用本地服务，目标站点和模型决策为脚本模拟。

## 六项回归

| 项目 | 验收结果 |
|---|---|
| C5 登录墙 | 同源单密码框登录页带 Account Security 标题或位于 /account/security 时可识别。新密码、确认密码和普通安全设置页仍排除。首屏触发时未调用模型，执行两步后触发时只上报一次 |
| 控制权版本恢复 | 交还事件回滚、M2 恢复人工控制、M3 写回失败的组合用故障注入覆盖。H2 验证 409 后只校正同一项目、会话、状态的更高人工版本。原请求仍返回冲突，下一次显式交还或审批成功。旧版本、已停止会话和 AGENT 持有时不覆盖本地状态 |
| 截图复核 | PostgreSQL 只读样例 14/14 通过。覆盖第 0 步、末步补帧、未配对、缺步、重复键、越界、异常重复、零帧和运行不存在等情形 |
| Profile 请求 401 | 任务页预填改用 M3 请求层。模拟 401 触发登录恢复，迟到的旧会话 401 不清理新会话 |
| 长目标回跳 | 本机 Chrome 使用生产构建和模拟认证接口，未登录和 Profile 401 两种入口均经登录页刷新后返回。100 个中文字符标题、2000 个中文字符目标，登录请求路径和查询串合计 1606 字符，目标逐字相同 |
| 自动回归 | CI 已配置为运行完整前端测试命令。本轮运行的是本地命令，新改动尚未执行远端 CI |

## 本机 PostgreSQL

新建的独立 schema 为 `m3_smoke_fix76_1227b`。[接口结果](pg-api.json)与[只读 SQL 输出](pg-evidence.txt)对应 4 个任务，10 对截图事件与产物全部 MATCHED。表内步号和序号逐项对应。

| 场景 | runId 前 8 位 | 终态 | 已执行动作 | 截图步号 | 截图 seq | 回放最大偏差 |
|---|---|---|---:|---|---|---:|
| 案例 | cd371182 | SUCCEEDED | 2 | 1、2 | 8、12 | 506 ms |
| 手动任务 | 22bd7626 | SUCCEEDED | 3 | 1、2、3 | 5、11、15 | 483 ms |
| 工作流 | 9cac440d | SUCCEEDED | 2 | 1、2 | 5、9 | 515 ms |
| 安全中心登录墙 | fd474b46 | FAILED / LOGIN_REQUIRED，符合预期 | 2 | 1、2、2 | 5、9、11 | 未测 |

三个成功任务均为 READY，七张证据图经内容接口取回并验证 JPEG 文件头。登录态任务的三张图核验了落库及配对。M6 收到一条 LOGIN_REQUIRED，profile_version 和 step_index 均为 2，Profile 由 VALID 变为 EXPIRED。这些数据仅来自本机，M2 的旧库需要在原环境独立复测。

## 接管复测

首次启动时旧版 Playwright 未识别安装在 Chrome 版本目录里的 chrome_elf.dll。确认文件存在后仅对隔离进程跳过宿主依赖检查。随后遇到一次画布已连接但首帧超时。M3 改为在接管请求前暂停只读订阅，失败时按任务状态恢复。

[第一轮](handoff-1.json)和[第二轮](handoff-2.json)分别使用新建的临时服务。两次运行中接管、两次确认页接管均成功。每次远端收到点击和随机英数字符，归还后 Agent 读回标记，控制版本从 1 变为 2。多标签并发关闭连接仍需 M2 单独处理。未使用线上账号或真实模型。

## 复跑

Maven 全量测试 491 项通过，Server 465 项含 M3 251 项，Worker 26 项，失败、错误和跳过均为 0。前端 45 项通过，含一份内置 8 条断言的错误消息脚本。契约、类型检查、生产构建均通过，Vite 提示部分分块超过 500 kB。

从仓库根执行下列命令。本机 Maven 测试 JVM 显式加载缓存中的 byte-buddy-agent 1.14.19。需要准备 Worker 对应的 Chromium、redis-server 和供 UI 加载的 playwright-core。Docker 测试默认使用 deploy-postgres-1。连接其他本地实例及新建隔离 schema 的方法见[复跑说明](../integration-20261226/README.md#队友复测)。

```powershell
.\mvnw.cmd -B -ntp package
npm.cmd run check
npm.cmd --prefix apps/web test
node.exe evidence/m3/scripts/check-run-evidence.test.mjs
node.exe evidence/m3/scripts/replay-smoke.mjs --week3 --c5
node.exe evidence/m3/scripts/replay-smoke.mjs --handoff
```

最后两条命令默认使用临时 H2。验证 PostgreSQL 时，只有倒数第二条命令需要本机新 schema 与数据库配置。可设置 `M3_UI_OUTPUT` 单独保存每轮浏览器截图。
