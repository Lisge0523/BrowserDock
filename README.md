# Mini Browser Use Agent · monorepo 骨架

> 状态：Week 1 骨架。前端 12 页占位路由齐全，Java 服务可启动，契约单一真源已建。
> 详细分工与边界见 `../01-调研与方案/Mini Browser Use Agent 调研与实施方案.md`。

## 目录

| 路径 | 内容 | 负责人 |
|---|---|---|
| `apps/web` | Vue 3 + Vite + Element Plus 前端（12 页占位路由） | 各模块前端部分 |
| `apps/server` | Spring Boot 3 主服务（任务控制面） | 各模块后端部分 |
| `apps/browser-worker` | Playwright Java 浏览器 Worker | M2 认领人 |
| `packages/contracts` | C1~C6 契约单一真源 + 生成脚本 | 全员，Week 1 冻结 |
| `deploy` | docker-compose 基础设施 | 全员共用 |
| `.github/workflows` | GitHub Actions CI | 组长维护 |

## 环境准备

> ⚠️ JDK 17 或 21 二选一（Spring Boot 3 要求 17+）。Maven **不用装**，仓库自带 Wrapper。
> Windows 用户请用 Git Bash 执行 `./mvnw`；CMD/PowerShell 用 `mvnw.cmd`。

```bash
node -v          # >=18
java -version    # 17 或 21
docker -v        # 可选，起基础设施时才需要
```

## 三步跑起来

```bash
# 1. 契约自检（零依赖）
npm run check:contracts

# 2. 前端
npm --prefix apps/web install
npm run dev:web          # http://localhost:5173

# 3. 后端（默认 H2 内存库，零外部依赖）
./mvnw -q -DskipTests package
java -jar apps/server/target/server-0.1.0-SNAPSHOT.jar
# 探活：curl http://localhost:8080/api/health
```

起完整基础设施（PostgreSQL + Redis + MinIO）：`npm run dev:infra`

## 协作规则

1. 从 `main` 切 `feature/v0.1/你的名字` 分支，**禁止直推 main**。
2. 改契约先改 `packages/contracts/openapi/v0.1.json`，跑 `npm run gen:types`，提 PR 全员 review。
3. 密钥只放 `.env`（已被 `.gitignore` 排除），**绝不提交**。
4. 每个 PR 必须过 CI（`npm run check` + `./mvnw test`）。

## 已验证（2026-11-27，本机 JDK 21）

- `npm run check:contracts` ✅ 6 条契约齐全
- `npm run gen:types` ✅ TS 类型生成正常
- `npm run build:web` ✅ vue-tsc + vite 构建通过（有 1MB chunk 警告，见下方风险）
- `./mvnw test` ✅ 1 个冒烟测试通过（Spring 上下文加载）
- `java -jar server.jar` ✅ 启动后 `/api/health` 返回 UP

> 坑已修复：父 POM 用 `spring-boot-dependencies` 导入而非继承 `spring-boot-starter-parent` 时，
> 子模块必须显式绑定 `spring-boot-maven-plugin` 的 `repackage` goal，否则打出的 jar 只有 4KB、
> `java -jar` 起不来。两个子模块 pom 已加 executions。

## 已知边界与风险（骨架阶段）

- **前端包体积 1MB**：Element Plus 全量引入导致，骨架阶段不优化；Week 2 各模块做完页面后按需引入再拆包。
- **Java DTO 未自动生成**：目前只有 TS 类型生成，Java DTO 需 Week 1 补 openapi-generator；在那之前禁止手写副本。
- **Worker 会话是内存 Map**：进程重启即丢失，控制权锁未实现；M2 认领人需用 Redis 改造。
- **WebSocket 帧协议未纳入 OpenAPI**：screencast 的帧格式需在 Worker 实现时补 schema。
- **前端页面都是占位**：路由与 meta.module 已固定，认领后只替换 component，别改路径。
- **docker-compose 密码是开发默认值**：部署到公网前必须换掉。
