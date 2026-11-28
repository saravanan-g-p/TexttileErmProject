# syntax=docker/dockerfile:1.7
# One image recipe for every backend module. Build with, for example:
#   docker build -f backend/Dockerfile --build-arg MODULE=services/master-data-service backend
# Base images: Maven 3.9.11 on Temurin 25 (build) and Temurin 25 JRE on Ubuntu Noble (runtime).

FROM maven:3.9.11-eclipse-temurin-25-noble AS build
WORKDIR /workspace
ARG MODULE
# Poms first, so dependency downloads are cached until a pom changes.
COPY pom.xml ./
COPY platform/platform-core/pom.xml platform/platform-core/
COPY platform/platform-test/pom.xml platform/platform-test/
COPY gateway/api-gateway/pom.xml gateway/api-gateway/
COPY services/master-data-service/pom.xml services/master-data-service/
COPY services/purchase-service/pom.xml services/purchase-service/
COPY services/inventory-sales-service/pom.xml services/inventory-sales-service/
COPY services/finance-reporting-service/pom.xml services/finance-reporting-service/
RUN --mount=type=cache,target=/root/.m2 \
    test -n "${MODULE}" && mvn -B -q -pl "${MODULE}" -am dependency:go-offline -DskipTests
COPY . .
# Tests run in CI (mvn verify, which needs Docker for Testcontainers); the image build only packages.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl "${MODULE}" -am package -DskipTests -DskipITs \
 && cp "${MODULE}"/target/*-SNAPSHOT.jar /workspace/app.jar \
 && java -Djarmode=tools -jar /workspace/app.jar extract --layers --launcher --destination /workspace/extracted

FROM eclipse-temurin:25-jre-noble
RUN groupadd --system erp && useradd --system --gid erp --home-dir /app --shell /usr/sbin/nologin erp
WORKDIR /app
COPY --from=build --chown=erp:erp /workspace/extracted/dependencies/ ./
COPY --from=build --chown=erp:erp /workspace/extracted/spring-boot-loader/ ./
COPY --from=build --chown=erp:erp /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=erp:erp /workspace/extracted/application/ ./
USER erp
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
