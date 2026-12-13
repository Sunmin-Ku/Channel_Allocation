FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /work/backend
COPY backend/pom.xml ./
RUN mvn -B dependency:go-offline
COPY backend/src ./src
COPY data /work/data
RUN mvn -B verify

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN command -v curl >/dev/null && groupadd --system workbench && useradd --system --gid workbench workbench
COPY --from=build /work/backend/target/workbench-0.1.0-SNAPSHOT.jar /app/workbench.jar
COPY data/starter /app/data
ENV STARTER_DATA_DIR=/app/data SERVER_ADDRESS=0.0.0.0
USER workbench
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70.0", "-jar", "/app/workbench.jar"]
