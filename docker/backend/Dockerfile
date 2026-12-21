# syntax=docker/dockerfile:1
FROM maven:3.9.11-eclipse-temurin-21-alpine AS build
WORKDIR /src
COPY backend/pom.xml backend/mvnw ./
COPY backend/.mvn .mvn
COPY backend/src src
RUN --mount=type=cache,target=/root/.m2 mvn -B --no-transfer-progress -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-alpine AS runtime
RUN addgroup -S -g 10001 app && adduser -S -D -u 10001 -G app app
WORKDIR /app
COPY --from=build --chown=10001:10001 --chmod=0644 /src/target/coffee-cake-backend-0.1.0-SNAPSHOT.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-Dfile.encoding=UTF-8","-Xmx768m","-XX:ActiveProcessorCount=2","-jar","/app/app.jar"]
