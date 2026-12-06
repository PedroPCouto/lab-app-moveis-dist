FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /build
ENV MAVEN_OPTS=-Xmx512m
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:25-jre-alpine
WORKDIR /app
COPY --from=build /build/target/iceibank-0.0.1-SNAPSHOT.jar app.jar
ENV DATA_DIR=/dados
VOLUME /dados
CMD ["java", "-jar", "app.jar"]
