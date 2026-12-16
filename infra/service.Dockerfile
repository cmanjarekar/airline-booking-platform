# Builds any of the four services: docker build -f infra/service.Dockerfile --build-arg MODULE=order-service .
FROM maven:3.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /src
COPY pom.xml .
COPY gds-stub gds-stub
COPY shopping-service shopping-service
COPY order-service order-service
COPY payment-service payment-service
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    mvn -B -q -pl ${MODULE} package -DskipTests && cp ${MODULE}/target/*.jar /app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
USER app
COPY --from=build /app.jar /app.jar
# G1 is set because the JVM picks the single-threaded collector in small containers.
# The memory outside the heap (threads, buffers, classes) needs room too.
ENTRYPOINT ["java", "-XX:+UseG1GC", "-XX:MaxRAMPercentage=60", "-jar", "/app.jar"]
