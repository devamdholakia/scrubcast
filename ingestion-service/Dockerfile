# Build the boot jar with the JDK, then run it on a smaller JRE image
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src

# Dependencies first so code changes don't re-download them
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew --no-daemon --quiet dependencies > /dev/null

COPY src src
RUN ./gradlew --no-daemon bootJar && cp build/libs/*-SNAPSHOT.jar app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system --no-create-home scrubcast
USER scrubcast
WORKDIR /app
COPY --from=build /src/app.jar app.jar
EXPOSE 8081
# Heap and GC come from JAVA_TOOL_OPTIONS in docker-compose
ENTRYPOINT ["java", "-jar", "app.jar"]
