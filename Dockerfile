# One image with everything: the server, the built dashboard and the SDK's example page.
FROM node:24-alpine AS frontend
WORKDIR /build
COPY sdk/package.json sdk/package-lock.json sdk/
COPY web/package.json web/package-lock.json web/
RUN npm ci --prefix sdk && npm ci --prefix web
COPY sdk sdk
COPY web web
RUN npm run build --prefix sdk && npm run build --prefix web

FROM maven:3.9-eclipse-temurin-21 AS server
WORKDIR /build
COPY server/pom.xml .
RUN mvn --batch-mode --quiet dependency:go-offline
COPY server/src src
COPY --from=frontend /build/web/dist src/main/resources/static
COPY --from=frontend /build/sdk/dist/index.global.js src/main/resources/static/sdk/dist/
COPY --from=frontend /build/sdk/examples src/main/resources/static/sdk/examples
# The tests need Docker themselves; CI runs them separately.
RUN mvn --batch-mode --quiet package -DskipTests && mv target/server-*.jar app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system argus
USER argus
COPY --from=server /build/app.jar /app.jar
# Leaves room outside the heap, so it fits on hosts with 512 MB.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app.jar"]
