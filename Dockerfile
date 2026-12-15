FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml lombok.config ./
COPY src src
RUN mvn -B package -DskipTests
FROM eclipse-temurin:21-jre
COPY --from=build /app/target/weather-sensor-api-1.0.0.jar /app.jar
ENTRYPOINT ["java","-jar","/app.jar"]
