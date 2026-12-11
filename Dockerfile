# syntax=docker/dockerfile:1.7

FROM eclipse-temurin:21-jdk-alpine AS jdk

FROM jdk AS jre

RUN jlink --add-modules ALL-MODULE-PATH --output /jre --strip-debug --no-header-files --no-man-pages


FROM jdk AS builder

RUN --mount=type=cache,id=apk-cache,target=/var/cache/apk apk add gcompat

WORKDIR /build

COPY gradle /build/gradle
COPY gradlew /build/gradlew
COPY build.gradle.kts /build/build.gradle.kts
COPY settings.gradle.kts /build/settings.gradle.kts

RUN chmod +x /build/gradlew

RUN --mount=type=cache,target=/root/.gradle /build/gradlew --no-daemon wrapper
RUN --mount=type=cache,target=/root/.gradle /build/gradlew --no-daemon dependencies

COPY src /build/src

RUN --mount=type=cache,target=/root/.gradle /build/gradlew --no-daemon bootJar

RUN mv /build/build/libs/*.jar /build/build/libs/app.jar
RUN java -Djarmode=tools -jar /build/build/libs/*.jar extract --layers --destination /extracted

FROM alpine:3

WORKDIR /app

COPY --from=jre /jre /jre

COPY --from=builder /extracted/dependencies/ ./
COPY --from=builder /extracted/spring-boot-loader/ ./
COPY --from=builder /extracted/snapshot-dependencies/ ./
COPY --from=builder /extracted/application/ ./

ENTRYPOINT ["/jre/bin/java", "-jar", "/app/app.jar"]
