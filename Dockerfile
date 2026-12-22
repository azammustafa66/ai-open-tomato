# Build stage: the image's own Gradle matches gradle-wrapper.properties (9.9.4), so no wrapper download.
FROM gradle:9.9.4-jdk21 AS build
WORKDIR /src
COPY settings.gradle.kts build.gradle.kts ./
RUN gradle dependencies --no-daemon -q > /dev/null
# lombok.config copies @Qualifier onto generated constructors; without it SecurityProblemHandler fails to wire.
COPY lombok.config ./
COPY src ./src
RUN gradle bootJar --no-daemon -x test

# Runtime stage: JRE only, non-root user.
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /src/build/libs/*.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
