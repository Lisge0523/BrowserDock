# syntax=docker/dockerfile:1.7
# 多阶段构建：编译用 JDK 17，运行用 JRE 17，减小镜像体积
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml ./pom.xml
COPY apps/server/pom.xml ./apps/server/pom.xml

# 这一行别删，它不是"没人用的 COPY"：apps/server/pom.xml 里 openapi-generator 插件的
# inputSpec 写的是 ${project.basedir}/../../packages/contracts/openapi/v0.1.json，
# 即 <仓库根>/packages/contracts/openapi/v0.1.json。Dockerfile 若不把它带进来，
# mvn 会在 generate-sources 阶段直接挂：
#   Could not find /app/packages/contracts/openapi/v0.1.json on the classpath
# 构建上下文是仓库根（docker-build.yml 与 deploy/docker-compose.yml 都是 context: .），
# 所以能取到；仓库根没有 .dockerignore，也不会被过滤掉。
# 只拷 openapi/ 一个子目录、不拷整个 packages/ —— 后者含 node_modules 和前端产物。
COPY packages/contracts/openapi ./packages/contracts/openapi

COPY apps/server/src ./apps/server/src

# 与 browser-worker 同一套做法：把宿主 ~/.m2/repository 当种子灌进构建期缓存。
# 本模块没有 driver-bundle 那种 165MB 单文件，容器内直连 Central 也能下完，只是慢
# （实测 archive/maven 走公网约 200KB/s）。配了 M2_REPO 就直接命中，0 下载。
RUN --mount=type=bind,from=m2repo,source=.,target=/m2seed,readonly \
    --mount=type=cache,target=/root/.m2/repository \
    if [ -z "$(ls -A /root/.m2/repository 2>/dev/null)" ]; then \
      cp -a /m2seed/. /root/.m2/repository/ \
        || echo "[build] 种子复制失败，退化为联网下载"; \
    fi \
    && mvn -q -f apps/server/pom.xml -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/apps/server/target/server-0.1.0-SNAPSHOT.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
