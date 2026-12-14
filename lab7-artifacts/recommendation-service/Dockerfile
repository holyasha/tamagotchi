# Build stage: Maven/JDK and dependencies are not copied into runtime.
ARG RUNTIME_IMAGE=eclipse-temurin:21-jre-alpine
FROM maven:3.9.9-eclipse-temurin-21 AS builder
WORKDIR /workspace
COPY pom.xml pom.xml
RUN mvn -B -DskipTests dependency:go-offline
COPY src ./src
COPY docker-health/HealthCheck.java /tmp/HealthCheck.java
RUN mvn -B -DskipTests package && mkdir -p /health && javac -d /health /tmp/HealthCheck.java

# Runtime can be switched for experiment 6: Alpine/JRE, Jammy/JRE, Distroless.
FROM ${RUNTIME_IMAGE} AS runtime
ARG APP_UID=10001
WORKDIR /app
COPY --from=builder --chown=${APP_UID}:${APP_UID} /workspace/target/recommendation-service-0.0.1-SNAPSHOT.jar /app/app.jar
COPY --from=builder /health /health
USER ${APP_UID}:${APP_UID}
EXPOSE 8083
HEALTHCHECK --interval=10s --timeout=3s --start-period=45s --retries=5 CMD ["java", "-XX:ActiveProcessorCount=1", "-XX:+UseSerialGC", "-Xms8m", "-Xmx24m", "-cp", "/health", "HealthCheck", "http://127.0.0.1:9083/actuator/health/readiness"]
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=55.0", "-XX:ActiveProcessorCount=2", "-jar", "/app/app.jar"]
