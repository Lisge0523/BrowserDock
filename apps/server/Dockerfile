# syntax=docker/dockerfile:1.7
# 多阶段构建：编译用 JDK 17，运行用 JRE 17，减小镜像体积
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml ./pom.xml
COPY apps/server/pom.xml ./apps/server/pom.xml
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
