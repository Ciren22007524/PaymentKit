# 收款台（payment-demo）映像檔。平常用 docker compose up 即可，不用手動 build。
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY payment-linepay/pom.xml payment-linepay/
COPY payment-demo/pom.xml payment-demo/
RUN mvn -B -ntp -q dependency:go-offline -pl payment-demo -am || true
COPY payment-linepay payment-linepay
COPY payment-demo payment-demo
RUN mvn -B -ntp -q package -pl payment-demo -am -DskipTests \
 && cp payment-demo/target/payment-demo-*.jar /app.jar

FROM eclipse-temurin:17-jre-alpine
RUN addgroup -S app && adduser -S app -G app && mkdir -p /app/data && chown app:app /app/data
WORKDIR /app
COPY --from=build /app.jar app.jar
COPY docker/entrypoint.sh /entrypoint.sh
USER app
ENV SERVER_ADDRESS=0.0.0.0 \
    PORT=8080 \
    DEMO_DB_URL="jdbc:h2:file:/app/data/paymentkit;DB_CLOSE_ON_EXIT=FALSE" \
    LINEPAY_MODE=mock \
    SERVER_FORWARD_HEADERS_STRATEGY=framework \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC"
EXPOSE 8080
VOLUME /app/data
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=5 \
  CMD wget -q -O /dev/null "http://127.0.0.1:${PORT}/login" || exit 1
ENTRYPOINT ["/entrypoint.sh"]
