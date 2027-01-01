# Build stage: compile and package the gateway (protoc runs inside Maven).
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY proto ./proto
COPY src ./src
RUN mvn -B -q package -DskipTests

# Runtime stage: slim JRE image with just the boot jar.
FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system app && mkdir data && chown app data
USER app
COPY --from=build /build/target/rest-gateway-1.0-SNAPSHOT.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
