# 多阶段构建：编译用 JDK 17，运行用 JRE 17，减小镜像体积
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml ./pom.xml
COPY apps/server/pom.xml ./apps/server/pom.xml
COPY apps/server/src ./apps/server/src
RUN mvn -q -f apps/server/pom.xml -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/apps/server/target/server-0.1.0-SNAPSHOT.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
