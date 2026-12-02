# 浏览器 Worker 镜像：Playwright Java + Chromium
# 边界：一容器一浏览器；浏览器版本与 pom.xml 中 playwright.version 必须匹配
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml ./pom.xml
COPY apps/browser-worker/pom.xml ./apps/browser-worker/pom.xml
COPY apps/browser-worker/src ./apps/browser-worker/src
RUN mvn -q -f apps/browser-worker/pom.xml -DskipTests package \
    && mvn -q -f apps/browser-worker/pom.xml exec:java \
       -Dexec.mainClass=com.microsoft.playwright.CLI \
       -Dexec.args="install chromium"

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/apps/browser-worker/target/browser-worker-0.1.0-SNAPSHOT.jar app.jar
# Chromium 二进制由构建阶段安装后拷入；运行环境只补系统库
ENV PLAYWRIGHT_BROWSERS_PATH=/ms-playwright
COPY --from=build /root/.cache/ms-playwright /ms-playwright
RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates fonts-liberation libasound2 libatk-bridge2.0-0 \
    libatk1.0-0 libcups2 libdrm2 libgbm1 libgtk-3-0 libnss3 \
    libx11-6 libx11-xcb1 libxcb1 libxcomposite1 libxdamage1 \
    libxext6 libxfixes3 libxi6 libxrandr2 libxtst6 \
    libfontconfig1 libfreetype6 libdbus-1-3 libexpat1 \
    libpango-1.0-0 libcairo2 xdg-utils \
    && rm -rf /var/lib/apt/lists/*
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
