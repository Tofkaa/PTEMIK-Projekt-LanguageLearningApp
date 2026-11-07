# Stage 1: Build the application
FROM maven:3.9.12-eclipse-temurin-21-alpine@sha256:8b2f036477a5bc9fbeb16cfb7301c484d7fff727b1c4907301ac665526bd7a8e AS build
WORKDIR /app

COPY pom.xml .
RUN mvn dependency:go-offline -B

COPY src ./src
RUN mvn clean package -DskipTests

# Stage 2: Run the application
FROM eclipse-temurin:21-jre-alpine@sha256:b48e02e0ea88d7bfb305335df94923bdef394905f4147dccd52e873cf17b1088
RUN apk upgrade --no-cache && apk add --no-cache 'libexpat>=2.10.0-r0' 'zlib>=1.4-r0'
RUN addgroup -S -g 10001 languageapp && adduser -S -D -H -u 10001 -G languageapp languageapp
WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:InitialRAMPercentage=10 -XX:MaxMetaspaceSize=256m -XX:ReservedCodeCacheSize=128m -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=10s --timeout=4s --start-period=150s --retries=6 CMD wget -q -T 3 -O /dev/null http://127.0.0.1:8080/actuator/health/readiness || exit 1

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
