# 빌드 스테이지
FROM amazoncorretto:21-alpine AS builder
WORKDIR /app

COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
RUN chmod +x gradlew && ./gradlew dependencies --no-daemon

COPY src ./src
RUN ./gradlew shadowJar --no-daemon

# 실행 스테이지
FROM amazoncorretto:21-alpine
WORKDIR /app

ENV TZ=Asia/Seoul

RUN apk add --no-cache tzdata

COPY cacert/simplex.der /tmp/simplex.der
RUN keytool -importcert \
        -file /tmp/simplex.der \
        -alias simplex-ca \
        -keystore "$JAVA_HOME/lib/security/cacerts" \
        -storepass changeit \
        -noprompt \
    && rm -f /tmp/simplex.der

COPY --from=builder /app/build/libs/etfBatch.jar ./etfBatch.jar

EXPOSE 7777
ENTRYPOINT ["java", "-XX:TieredStopAtLevel=1", "-jar", "/app/etfBatch.jar"]
