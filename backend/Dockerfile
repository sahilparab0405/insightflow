# Multi-stage build for InsightFlow Spring Boot Backend (Render Free 512 MB target)
FROM eclipse-temurin:21-jdk-jammy AS build

WORKDIR /workspace
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src src
RUN ./mvnw -B package -DskipTests

FROM eclipse-temurin:21-jre-jammy AS runtime

RUN groupadd --system insightflow && useradd --system --gid insightflow insightflow
WORKDIR /app

COPY --from=build /workspace/target/insightflow-backend-*.jar app.jar
RUN chown -R insightflow:insightflow /app

# Budget total JVM RSS (Heap + Metaspace + Stacks + Code Cache) inside 512 MB cgroup
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+UseSerialGC -Xss512k -XX:ReservedCodeCacheSize=48m"
ENV SERVER_ADDRESS="0.0.0.0"

USER insightflow
EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java -Dserver.port=${PORT:-8080} -Dserver.address=0.0.0.0 -jar /app/app.jar"]
