# Stage 1: build the jar with Maven (nothing needs to be installed on your machine)
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
# download libraries once; Docker caches this layer between builds
RUN mvn -B -q dependency:go-offline
COPY src ./src
# tests run in CI on GitHub; skip them here so the image builds faster
RUN mvn -B -q package -DskipTests

# Stage 2: small runtime image with only Java 17 and the jar
FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system opendesk && mkdir -p /app/logs && chown opendesk /app/logs
COPY --from=build /app/target/*.jar app.jar
COPY evals ./evals
# don't run as root
USER opendesk
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
