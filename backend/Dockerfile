# Build stage: compile and lay out the app with the Gradle wrapper.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew --no-daemon dependencies > /dev/null
COPY src src
RUN ./gradlew --no-daemon installDist

# Run stage: only the JRE and the built app.
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/build/install/nook-backend /app
ENV PORT=8080
EXPOSE 8080
CMD ["/app/bin/nook-backend"]
