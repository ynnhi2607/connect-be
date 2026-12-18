# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk-jammy AS builder
WORKDIR /workspace

COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle
COPY core/build.gradle ./core/
COPY stream/build.gradle ./stream/
COPY api/build.gradle ./api/
RUN --mount=type=cache,target=/root/.gradle ./gradlew :api:dependencies --no-daemon -q > /dev/null

COPY core/src ./core/src
COPY stream/src ./stream/src
COPY api/src ./api/src
RUN --mount=type=cache,target=/root/.gradle ./gradlew :api:bootJar --no-daemon -x test \
    && java -Djarmode=tools -jar api/build/libs/app.jar extract --layers --launcher --destination /workspace/extracted


FROM eclipse-temurin:21-jre-jammy AS runtime

RUN groupadd --gid 10001 connect \
    && useradd --uid 10001 --gid connect --no-create-home --shell /usr/sbin/nologin connect

WORKDIR /app
# Layered copy: dependencies change rarely, so pulls after a code change only fetch the last layer.
COPY --from=builder --chown=connect:connect /workspace/extracted/dependencies/ ./
COPY --from=builder --chown=connect:connect /workspace/extracted/spring-boot-loader/ ./
COPY --from=builder --chown=connect:connect /workspace/extracted/snapshot-dependencies/ ./
COPY --from=builder --chown=connect:connect /workspace/extracted/application/ ./

USER connect
EXPOSE 8080
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
