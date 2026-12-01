# 共享契约包

**唯一真源**：`openapi/v0.1.json`。C1~C6 六条契约的字段定义都在这里。

## 规则

1. 前端 TS 类型、后端 Java DTO 都由本文件生成，**禁止手写副本**。
2. Week 1 冻结后，改字段必须改本文件 + 提 PR + 全员 review，不允许在各自分支私改。
3. 改完真源后运行 `npm run gen:types` 重新生成前端类型。

## 当前状态

- ✅ 契约自检脚本（零依赖）：`npm run check:contracts`
- ✅ TS 类型生成：`npm run gen:types`
- ⚠️ Java DTO 生成：骨架阶段未接入，Week 1 由 M2/M3 认领人补 `openapi-generator-maven-plugin`
- ⚠️ WebSocket 帧协议（C2 的 screencast 部分）尚未纳入 OpenAPI，需要在 Worker 实现时补 schema
