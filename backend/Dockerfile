# One image for both run modes: SPRING_PROFILES_ACTIVE=api or worker (ADR-006).
# Build from the repo root:  docker build -f backend/Dockerfile .
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY backend/pom.xml backend/
COPY mock-billers/pom.xml mock-billers/
# Download dependencies in their own layer, so code changes don't re-download the internet.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q -B -pl backend -am dependency:go-offline
COPY backend/src backend/src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q -B -pl backend -am -DskipTests package \
 && cp backend/target/billpay-backend-*.jar /src/app.jar

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 billpay
WORKDIR /app
COPY --from=build /src/app.jar app.jar
USER billpay
EXPOSE 8080 8081
# Container-aware heap: use up to 75% of the memory limit Docker gives us.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
