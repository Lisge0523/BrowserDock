# 共享契约包

**唯一真源**：`openapi/v0.1.json`。C1~C6 六条契约的字段定义都在这里。

## 规则

1. 前端 TS 类型、后端 Java DTO 都由本文件生成，**禁止手写副本**。
2. Week 1 冻结后，改字段必须改本文件 + 提 PR + 全员 review，不允许在各自分支私改。
3. 改完真源后运行 `npm run gen:types` 重新生成前端类型。

## 当前状态

- ✅ 契约自检脚本（零依赖）：`npm run check:contracts` —— 6 条契约声明齐全，12 个 operationId 唯一
- ✅ TS 类型生成：`npm run gen:types` —— 支持 `$ref` / `enum`（生成字面量联合）/ `array` / `nullable` / `oneOf`，30 个 schema
- ✅ C2（会话生命周期 9 个操作）+ C4（证据帧 / 回放清单）已合入真源，2026-12-07
- ✅ 与 M3 的对接结论已落库：`observationId` / `ref`（下标语义）/ `staleRef` / `wait` / `InputEvent`（WS 上行）/ `M2ErrorCode`
- ⚠️ Java DTO 生成：骨架阶段未接入，Week 1 由 M2/M3 认领人补 `openapi-generator-maven-plugin`
- ⚠️ WebSocket 帧协议（C2 的 screencast 部分）无法用 OpenAPI 表达，真源另立 `ws/v0.1.md`，本文件只留指针

## 生成器边界（别指望它做更多）

- 只产 TS，不产 Java DTO，不产运行时校验（Zod 之类）；校验在后端做，前端只信类型。
- `oneOf` 只做类型联合，不生成 discriminator 判别。
- 内联对象超过 3 层降级为 `Record<string, unknown>`，要结构就提到 `components.schemas`。
- `$ref` 旁边的 `nullable` 在 OAS 3.0 语义上无效，脚本不会补 `| null`；要可空请把 `nullable` 写进被引用 schema 本身。

