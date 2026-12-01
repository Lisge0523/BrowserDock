# 浏览器 Worker 镜像：Playwright Java + Chromium
# 边界：一容器一浏览器；浏览器版本与 pom.xml 中 playwright.version 必须匹配
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY ../../pom.xml ./pom.xml
COPY pom.xml ./apps/browser-worker/pom.xml
COPY src ./apps/browser-worker/src
RUN mvn -q -f apps/browser-worker/pom.xml -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/apps/browser-worker/target/browser-worker-0.1.0-SNAPSHOT.jar app.jar
# 安装 Chromium 及系统依赖（Playwright 官方镜像脚本）
RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates fonts-liberation libasound2 libatk-bridge2.0-0 \
    libatk1.0-0 libcups2 libdrm2 libgbm1 libgtk-3-0 libnss3 \
    libxcomposite1 libxdamage1 libxfixes3 libxrandr2 xdg-utils \
    && rm -rf /var/lib/apt/lists/*
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
