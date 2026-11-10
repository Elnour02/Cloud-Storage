FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace

COPY pom.xml .
COPY src ./src
RUN mvn -B package dependency:copy-dependencies \
    -DincludeScope=runtime \
    -DoutputDirectory=target/dependency

FROM eclipse-temurin:17-jre
WORKDIR /app

COPY --from=build /workspace/target/cloudServer-1.0-SNAPSHOT.jar /app/app.jar
COPY --from=build /workspace/target/dependency /app/dependency

EXPOSE 8080
ENTRYPOINT ["java", "-cp", "/app/app.jar:/app/dependency/*", "elnour.Main"]