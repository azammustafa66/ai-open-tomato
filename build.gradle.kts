plugins {
    java
    jacoco
    id("org.springframework.boot") version "4.1.4"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "com.tomato"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

// Version pairing verified against Maven Central POMs (see HANDOFF.md > Versions).
extra["springModulithVersion"] = "2.1.3"
extra["springAiVersion"] = "2.0.4"
val springdocVersion = "3.2.0"
val bucket4jVersion = "8.23.0"

dependencyManagement {
    imports {
        mavenBom("org.springframework.modulith:spring-modulith-bom:${property("springModulithVersion")}")
        mavenBom("org.springframework.ai:spring-ai-bom:${property("springAiVersion")}")
    }
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:$springdocVersion")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-security")
    // JWT resource server (Nimbus JOSE): verifies the HS256 tokens JwtService issues with the same secret.
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    // AI support (M7): Gemini through Spring AI's Google GenAI starter; version from the Spring AI BOM (2.0.4).
    implementation("org.springframework.ai:spring-ai-starter-model-google-genai")
    // Rate limiting (bonus): token buckets in Redis through Bucket4j's Lettuce backend (atomic CAS, no Lua of our own).
    implementation("com.bucket4j:bucket4j_jdk17-lettuce:$bucket4jVersion")
    runtimeOnly("org.postgresql:postgresql")
    // Lombok (version from Spring Boot's dependency management): constructors and loggers. Settings in lombok.config.
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")
    testCompileOnly("org.projectlombok:lombok")
    testAnnotationProcessor("org.projectlombok:lombok")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

// Coverage gate (Phase 9): `./gradlew check` fails below 80% line coverage. Exclude only code with no
// logic; every exclusion is listed in HANDOFF.md > Phase 9. Never lower the threshold.
val coverageExclusions = listOf(
    "com/tomato/live/TomatoLiveApplication.class",
)

val minimumLineCoverage = "0.80".toBigDecimal()

tasks.test {
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    classDirectories.setFrom(files(classDirectories.files.map { fileTree(it) { exclude(coverageExclusions) } }))
    reports {
        xml.required = true
        html.required = true
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    classDirectories.setFrom(files(classDirectories.files.map { fileTree(it) { exclude(coverageExclusions) } }))
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = minimumLineCoverage
            }
        }
    }
}

tasks.check {
    dependsOn(tasks.jacocoTestCoverageVerification)
}
