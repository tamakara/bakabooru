# syntax=docker/dockerfile:1

# ==========================================
# Stage 1: Build Frontend (Vue 3 + Vite)
# ==========================================
FROM node:20-alpine AS frontend-builder

WORKDIR /frontend
RUN corepack enable && corepack prepare pnpm@9.1.0 --activate

COPY frontend/package.json frontend/pnpm-lock.yaml ./
RUN --mount=type=cache,target=/root/.local/share/pnpm/store pnpm install --frozen-lockfile

COPY frontend/ ./
RUN pnpm run build

# ==========================================
# Stage 2: Build Backend Core + Embedded Static UI
# ==========================================
FROM maven:3.9-eclipse-temurin-21 AS backend-builder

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

COPY backend/core/pom.xml ./
COPY backend/core/src ./src
COPY --from=frontend-builder /frontend/dist ./src/main/resources/static

RUN --mount=type=cache,target=/root/.m2/repository mvn clean package -DskipTests

# ==========================================
# Stage 3: Minimal Runtime (JRE 21 Alpine)
# ==========================================
FROM eclipse-temurin:21-jre-alpine

WORKDIR /app
RUN mkdir -p /data/media

COPY --from=backend-builder /backend/target/*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
