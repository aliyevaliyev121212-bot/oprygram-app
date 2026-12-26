FROM gradle:8.9-jdk17 AS build
WORKDIR /workspace
COPY gradle gradle
COPY build.gradle.kts settings.gradle.kts gradle.properties ./
COPY server server
RUN gradle :server:installDist -PserverOnly --no-daemon --stacktrace

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY --from=build /workspace/server/build/install/server /app
COPY catalog /app/catalog
COPY assets /app/assets
COPY docs /app/docs
RUN mkdir -p /data/files /data/releases
ENV JAVA_OPTS="-XX:InitialRAMPercentage=25.0 -XX:MaxRAMPercentage=65.0 -XX:MaxMetaspaceSize=128m"
EXPOSE 3000
ENTRYPOINT ["/app/bin/server"]
