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

```bash
git clone https://github.com/huhu-888/mini-browser-use-agent.git
cd mini-browser-use-agent
node -v          # >=18
java -version    # 必须是 17 或 21（Spring Boot 3 要求 17+）
docker -v        # 可选；起基础设施或 Worker 时才需要，且 Docker 守护进程要开着
```

> ⚠️ **JDK 必须自己装，Maven 不用装**（仓库自带 Wrapper）。
> 若 `java -version` 显示 `1.8.x`，说明 JDK 没配好：把 `JAVA_HOME` 指向 JDK 17/21，
> 并把 `%JAVA_HOME%\bin` 放到 PATH 前面，否则 `./mvnw` 会失败。
> Windows 用户用 Git Bash 执行 `./mvnw`；CMD/PowerShell 用 `mvnw.cmd`。
>
> ⚠️ **不用装 Browser Use SDK**。本项目只用 Playwright Java（Maven 自动下载依赖）
> + 模型 API Key（放本地 `.env`）。要在本机跑 browser-worker，需先装一次 Chromium：
> ```bash
> ./mvnw -pl apps/browser-worker exec:java \
>   -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="install chromium"
> ```
> 用 Docker 起 Worker 时镜像已内置浏览器，不需要手动装。首次构建镜像前，建议在
> `deploy/.env` 写一行 `M2_REPO=<本机 ~/.m2/repository 绝对路径>`（原因见文末「已知边界」）。

### 模型 Key 怎么申请（要跑真实任务时才需要）

统一用**阿里云百炼**，POC 实测走的就是这条，新用户有免费额度：

1. 打开阿里云百炼控制台，开通服务；
2. 左侧「API-Key 管理」→ 创建 Key，复制保存（只显示一次）；
3. 复制 `.env.example` 为 `.env`，把 Key 填进 `DEEPSEEK_API_KEY`。

`.env.example` 里其余两项已配好实测值：`DEEPSEEK_BASE_URL=https://dashscope.aliyuncs.com/compatible-mode/v1`、
`DEEPSEEK_MODEL=deepseek-v4.1-flash`。变量名虽叫 `DEEPSEEK_*` 但走的是百炼接口，这是历史命名，别改。
**Key 只放本地 `.env`，绝不提交、不发群里。** 只想起前后端看骨架的话，不需要 Key。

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
（在仓库根目录执行；首次会拉镜像，需联网且 Docker 已启动）。

## 协作规则

**动手前先读 `COLLABORATION.md`**——那里写清了每个模块的自留地在哪、哪些文件绝对不要改、契约怎么改、撞车了怎么处理。

1. 从 `main` 切 `feature/v0.1/你的名字` 分支，**禁止直推 main**。
2. 改契约先改 `packages/contracts/openapi/v0.1.json`，跑 `npm run gen:types`，提 PR 全员 review。
3. 密钥只放 `.env`（已被 `.gitignore` 排除），**绝不提交**。
4. 每个 PR 必须过 CI（`npm run check` + `./mvnw test`）。

## 已验证（2026-12-02 重新干净克隆复验，JDK 21）

- `git clone https://github.com/huhu-888/mini-browser-use-agent.git` ✅ HTTPS 直接可拉（Public），41 个文件
- `npm run check:contracts` ✅ 6 条契约齐全
- `npm run gen:types` ✅ TS 类型生成正常
- `npm run build:web` ✅ vue-tsc + vite 构建通过（有 1MB chunk 警告，见下方风险）
- `./mvnw test` ✅ 1 个冒烟测试通过（Spring 上下文加载）
- `java -jar server.jar` ✅ 启动后 `/api/health` 返回 UP

## M2 已接上的操作（2026-12-10 端到端实测）

`create` / `get` / `list` / `stop` / `observation` / `control` / `act` / `snapshots` 八个动作
全部在真 Chromium 上跑通过一次完整回路：建会话 → 观察 → `act(navigate)` 进 example.com →
再观察 → `act(click)` 点 "Learn more" 真的跳到 iana.org → 白名单外的导航返
`200 + error.code=NAVIGATION_BLOCKED`（页面没被碰）→ `snapshots` 落一张 85KB 永久存证帧
并回读 200 → `control` 转 HUMAN 后 agent 的 `act` 返 409 → 用旧版本号转让返 409
`session-version-conflict` → 正确版本转回 AGENT。

还差 `ws-ticket` + WS 帧通道，以及录像链路的两个读接口（`/recording`、`/recording/frames`）
——后者 worker 侧采帧逻辑还没有，`SessionDtos.Recording` 也还缺 manifest/startedAt/durationMs
等字段，M4 的回放页要等这条链。

`./mvnw -pl apps/server test` 现有 27 个测试（其中 13 个是 control/act/snapshots 的规则用例，
钉住"版本不符/帧过期/控制权在人手上不得碰页面""业务失败走 200+ok=false""白名单按域名后缀匹配、
挡掉 evilexample.com""存证帧永不被 24h 清理"这几条）。

> 坑已修复：父 POM 用 `spring-boot-dependencies` 导入而非继承 `spring-boot-starter-parent` 时，
> 子模块必须显式绑定 `spring-boot-maven-plugin` 的 `repackage` goal，否则打出的 jar 只有 4KB、
> `java -jar` 起不来。两个子模块 pom 已加 executions。

## 已知边界与风险（骨架阶段）

- **前端包体积 1MB**：Element Plus 全量引入导致，骨架阶段不优化；Week 2 各模块做完页面后按需引入再拆包。
- **Java DTO 未自动生成**：目前只有 TS 类型生成，Java DTO 需 Week 1 补 openapi-generator；在那之前禁止手写副本。
- **Worker 会话是内存 Map**：进程重启即丢失，恢复靠 server 侧 READY + worker 失联检测。
- **控制权 CAS 不用 Redis**（2026-12-10）：`control_version` 就在 `browser_session` 表里，
  转让是一条 `UPDATE ... SET version = version + 1 WHERE id = ? AND version = ?`，
  受影响行数为 0 就返 409。加一层 Redis 只会多一个"缓存和库不一致"的失败模式，
  而一期的会话量（单 worker 4 个）根本不需要它。worker 始终是无状态执行手，不做权限判断。
- **WebSocket 帧协议未纳入 OpenAPI**：screencast 的帧格式需在 Worker 实现时补 schema。
- **前端页面都是占位**：路由与 meta.module 已固定，认领后只替换 component，别改路径。
- **Docker 镜像已实测可构建**（2026-12-09）：`deploy-server`（540MB）与 `deploy-browser-worker`（2.05GB）都能在本机构建；worker 镜像内 Chromium 实跑通过（headless 渲染正常、依赖无缺失、应用 2.2s 起在 8081）。
  构建 worker 前**建议**在 `deploy/.env` 写 `M2_REPO=<本机 ~/.m2/repository 绝对路径>`：`driver-bundle` 是 165MB 单文件，容器内直连 Maven Central 会在 13MB 处断流；配了就走宿主缓存，实测 maven 阶段 0 下载。不配也能构建，只是要联网硬拉。
  另：`eclipse-temurin:17-jre` 是浮动 tag，2026-12-09 已指向 Ubuntu 25.10，`libasound2` 改名 `libasound2t64`；Dockerfile 里改成了「固定名先装、改过名的逐个试」，发行版换代不用再动它。
- **docker-compose 密码是开发默认值**：部署到公网前必须换掉。
