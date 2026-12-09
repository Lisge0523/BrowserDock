# 契约变更记录

> **每次合入改了 `openapi/v0.1.json` 的 PR，在这里加一行。**
> 不写代码细节，只写三件事：**改了什么、影响了谁、对方要动什么手**。
> 目的只有一个：别人 pull 之前看一眼，就知道自己那份 patch / 文档还成不成立。

**计数以 `npm run check:contracts` 的输出为准，不要在文档里手抄。**

当前：`6 条契约，29 个操作，64 个 schema，24 个错误码`

---

| 日期 | 合并 | 改了什么 | 影响谁 / 对方要做什么 |
|---|---|---|---|
| 12-08 23:04 | #4 `2c8bf7b` | `check.mjs` 放宽错误体规则：接受 `allOf[0]=ErrorBody` 的扩展体（≥2 项），不再只认 `$ref ErrorBody` | **全员**：C5 的 `ProfileConflictError` 属于合规写法；自己的 4xx 仍只允许这两种写法，仍禁止 inline |
| 12-09 11:22 | #5 `60c483d` | C3 事后审计 4 条必改：补 3 个 404/409 码、`profile-version-invalid` 改 kebab、3 处 409 统一 `session-version-conflict`、`TaskEvent` 去三态（`payload` 进 required + `nullable`） | **M3**：`TaskEvent.payload` 现在必填，可空要显式 `null`；**M4**：读事件时 `payload` 不再可能是「字段缺失」 |
| 12-09 11:40 | #6 `1b441f7` | 新增 3 个 path：`POST /profiles/load`、`GET /sessions/{id}/recording`、`GET /sessions/{id}/recording/frames`；新增 4 个 schema：`LoadProfileRequest`、`ProfileConflictError`、`RecordingFrame`、`RecordingFramesPage`；新增 4 个码：`profile-version-conflict`、`profile-login-required`、`profile-not-verified`、`recording-not-found`；`listRecordingFrames` 分页 `default=200 / max=500` | **M6**：`ProfileConflictError` 由 C2 真源持有，C5 的同名列必须逐键一致；**M4**：录像接口就绪，分页参数按 200/500 |
| 12-09 13:23 | #7 `7dd185c` | **删掉 `POST /profiles/load`**（归 C5 overlay，base 不留重复定义）；`ProfileConflictError` 的 `code` 收成三值枚举、`requestedVersion` 移出 required；`CreateSessionRequest` 加 `purpose`（`run`/`verify`，默认 `run`）与 404 `profile-not-found` / 410 `profile-deleted`；新增 2 个码 | **M6 强影响**：① base 已无 `/profiles/load`，overlay 里的 `get: x-remove` 变 no-op；② `profile-not-found`/`profile-deleted` 已在码表，别重复补；③ 你的 patch 若整段覆盖 `CreateSessionRequest` 会删掉 `purpose`，重生成时只写要改的键；**M3**：枚举多了 2 个与你无关的码 |
| 12-09 13:57 | #8 `7ca065f` | 纯文档：新增 `CONTRIBUTING.md`（契约维护手册），`COLLABORATION.md` §4 加指针 | 无契约变更 |
| 12-09 14:07 | #9 `cddb721` | 纯文档：`README.md` 前缀归属表补成 16 行完整版 | 无契约变更；补码前先查前缀归属 |
| 12-09 14:25 | #10 | `check.mjs` 输出补 schema 计数；新增本文件；`CONTRIBUTING.md` 写明「计数不手抄」；`README.md` 去掉手抄的合计行 | 无契约变更；此后的文档一律引用 check 输出 |
| 12-09 14:35 | #11 | `ProfileConflictError`：`profileId` 加 `maxLength: 64`，`requestedVersion` / `currentVersion` 加 `format: int64` | **M6**：与 C5 侧现在逐键一致，overlay 覆盖不再产生差异；**无调用方改动**——`format`/`maxLength` 不进 TS 类型，`src/types.ts` 无 diff |
| 12-09 15:47 | #13 | **纯 description，无结构调整**：`idleTimeoutSeconds` 写清「什么算活跃」——只有 act / WS input / control / snapshot 续期，GET 类一律不续期；`lastActiveAt` 写明它是唯一计时锚点且不能用 `lastFrameAt` 代替；`observeSession` 标注不续期 | **M6 / M4**：轮询 `observation` 或 `getSession` **不能保活**，想留住会话必须发 act 或 input；`timeout_auto_release` 的语义定为「空闲回收时先收回控制权再转 STOPPING」，不是另一套控制权超时；**代码无需改**——`src/types.ts` 无 diff |

---

## 加一行的判断标准

改了 `openapi/v0.1.json` 才写，纯文档 / 纯脚本改动写「无契约变更」但不留空行——**留空行比漏记更糟**。

「影响谁」这一列不要写「全体」，写具体：谁要重生成 patch、谁要改调用、谁什么都不用做。

## 为什么要这个文件

2026-12-09 一天内 base 变了两轮（`1b441f7` → `7dd185c`），两份对外文档里的 `28/30/64/22`、`schema + 12`、`README 补 7 行` 全部过期，靠口头通知补了两轮。数字会漂，**记录不会**。
