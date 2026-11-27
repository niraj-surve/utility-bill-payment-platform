# The three fake billers (electricity, water, broadband) for local runs and demos.
# Build from the repo root:  docker build -f mock-billers/Dockerfile .
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY backend/pom.xml backend/
COPY mock-billers/pom.xml mock-billers/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q -B -pl mock-billers -am dependency:go-offline
COPY mock-billers/src mock-billers/src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q -B -pl mock-billers -am -DskipTests package \
 && cp mock-billers/target/billpay-mock-billers-*.jar /src/app.jar

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 mock
WORKDIR /app
COPY --from=build /src/app.jar app.jar
USER mock
EXPOSE 9090
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
