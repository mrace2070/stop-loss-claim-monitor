# syntax=docker/dockerfile:1.7

# ---------- Build stage ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# Resolve dependencies in a cacheable layer first.
COPY pom.xml .
RUN mvn -q -B -DskipTests dependency:go-offline

# Then bring the source in and package.
COPY src src
RUN mvn -q -B -DskipTests package

# ---------- Runtime stage ----------
FROM eclipse-temurin:21-jre
WORKDIR /app

# Non-root user for the runtime.
RUN groupadd --system app && useradd --system --gid app --home /app app
USER app

COPY --from=build --chown=app:app /workspace/target/*.jar /app/app.jar

EXPOSE 8080
ENV JAVA_OPTS=""

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
