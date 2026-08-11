# =====================================================================
# Multi-stage build.
#
# Stage 1 compiles; stage 2 ships. The runtime image therefore contains no
# Maven, no JDK, no source, and no ~/.m2 cache - which is both a much smaller
# image and a much smaller attack surface than the common single-stage
# "FROM maven, COPY ., mvn package, java -jar" pattern.
# =====================================================================

# ---------- Stage 1: build ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# Dependencies are resolved in their own layer, before the source is copied.
# Docker caches this layer as long as pom.xml is unchanged, so an ordinary code
# change rebuilds in seconds instead of re-downloading the world.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q clean package -DskipTests

# ---------- Stage 2: runtime ----------
# JRE, not JDK: no compiler or debug tooling in production.
FROM eclipse-temurin:21-jre-alpine AS runtime

# Non-root. A container process running as uid 0 that is compromised is one
# kernel or runtime bug away from the host; running as an unprivileged user is
# the cheapest meaningful hardening step available.
RUN addgroup -S app && adduser -S -G app app

WORKDIR /app
COPY --from=build /build/target/*.jar app.jar
RUN mkdir -p /app/data/uploads && chown -R app:app /app
USER app

EXPOSE 8080

# Heap is expressed as a percentage of the *container* limit rather than a fixed
# -Xmx. A hard-coded -Xmx that exceeds the cgroup limit gets the JVM OOM-killed
# by the kernel with no Java stack trace, which is a miserable thing to debug.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:InitialRAMPercentage=40 \
  -XX:+ExitOnOutOfMemoryError \
  -XX:+UseContainerSupport \
  -Djava.security.egd=file:/dev/./urandom"

# Uses the Actuator readiness probe rather than a raw TCP check: the port is
# open long before Flyway has migrated and the AI beans are wired.
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD wget -q --spider http://localhost:8080/actuator/health/readiness || exit 1

# exec form via sh -c so JAVA_OPTS expands, while the JVM still receives SIGTERM
# for the graceful shutdown configured in application.yml.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
