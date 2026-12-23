# Build stage: the image's own Gradle matches gradle-wrapper.properties (9.9.4), so no wrapper download.
FROM gradle:9.9.4-jdk21 AS build
WORKDIR /src
COPY settings.gradle.kts build.gradle.kts ./
RUN gradle dependencies --no-daemon -q > /dev/null
# lombok.config copies @Qualifier onto generated constructors; without it SecurityProblemHandler fails to wire.
COPY lombok.config ./
COPY src ./src
RUN gradle bootJar --no-daemon -x test

# Runtime stage: JRE only, non-root user. redis-server is only started when EMBEDDED_REDIS=true (Fly.io);
# docker-compose runs its own Redis and leaves the flag unset.
FROM eclipse-temurin:21-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends redis-server \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /src/build/libs/*.jar app.jar
COPY --chmod=755 docker-entrypoint.sh /app/docker-entrypoint.sh
USER app
EXPOSE 8080
ENTRYPOINT ["/app/docker-entrypoint.sh"]
