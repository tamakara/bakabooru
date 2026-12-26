# syntax=docker/dockerfile:1

FROM maven:3.9-eclipse-temurin-21 AS builder

WORKDIR /backend

RUN mkdir -p /root/.m2 && \
    printf '%s\n' \
      '<settings xmlns="http://maven.apache.org/SETTINGS/1.0.0"' \
      '          xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"' \
      '          xsi:schemaLocation="http://maven.apache.org/SETTINGS/1.0.0 https://maven.apache.org/xsd/settings.xsd">' \
      '  <profiles>' \
      '    <profile>' \
      '      <id>cn-mirrors</id>' \
      '      <repositories>' \
      '        <repository><id>tencent</id><url>https://mirrors.cloud.tencent.com/nexus/repository/maven-public/</url></repository>' \
      '        <repository><id>huawei</id><url>https://repo.huaweicloud.com/repository/maven/</url></repository>' \
      '        <repository><id>central</id><url>https://repo.maven.apache.org/maven2</url></repository>' \
      '      </repositories>' \
      '      <pluginRepositories>' \
      '        <pluginRepository><id>tencent</id><url>https://mirrors.cloud.tencent.com/nexus/repository/maven-public/</url></pluginRepository>' \
      '        <pluginRepository><id>huawei</id><url>https://repo.huaweicloud.com/repository/maven/</url></pluginRepository>' \
      '        <pluginRepository><id>central</id><url>https://repo.maven.apache.org/maven2</url></pluginRepository>' \
      '      </pluginRepositories>' \
      '    </profile>' \
      '  </profiles>' \
      '  <activeProfiles><activeProfile>cn-mirrors</activeProfile></activeProfiles>' \
      '</settings>' > /root/.m2/settings.xml

COPY pom.xml ./
COPY src ./src

RUN --mount=type=cache,target=/root/.m2/repository mvn clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine

WORKDIR /app
RUN mkdir -p /data/media

COPY --from=builder /backend/target/*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
