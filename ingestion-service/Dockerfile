# Build the boot jar, then run it on a smaller JRE image. The Gradle image matches the wrapper version
# and skips the wrapper's download, which Docker Desktop on the owner's PC could not fetch from GitHub
FROM gradle:9.8.2-jdk21 AS build
WORKDIR /src

# Dependencies first so code changes don't re-download them
COPY settings.gradle.kts build.gradle.kts ./
RUN gradle --no-daemon --quiet dependencies > /dev/null

COPY src src
RUN gradle --no-daemon bootJar && cp build/libs/*-SNAPSHOT.jar app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system --no-create-home scrubcast
USER scrubcast
WORKDIR /app
COPY --from=build /src/app.jar app.jar
EXPOSE 8081
# Heap and GC come from JAVA_TOOL_OPTIONS in docker-compose
ENTRYPOINT ["java", "-jar", "app.jar"]
