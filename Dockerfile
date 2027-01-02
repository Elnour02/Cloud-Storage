FROM maven:3.10.0-eclipse-temurin-25 AS test
WORKDIR /workspace

COPY pom.xml .
COPY src ./src

RUN mvn -B test

FROM test AS build
RUN mvn -B package -DskipTests dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=target/dependency

FROM eclipse-temurin:25-jre
WORKDIR /app

RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg && rm -rf /var/lib/apt/lists/*

COPY --from=build /workspace/target/cloud-storage-1.0-SNAPSHOT.jar /app/app.jar
COPY --from=build /workspace/target/dependency /app/dependency

ARG PORT=8080
EXPOSE ${PORT}
ENTRYPOINT ["java", "-cp", "/app/app.jar:/app/dependency/*", "io.github.elnour02.cloudstorage.Main"]