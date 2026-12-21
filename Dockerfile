# --- Etap 1: budowanie aplikacji (Maven + Java 21) ---
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
# Najpierw sam pom.xml, żeby biblioteki pobierały się tylko przy zmianie zależności
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package && cp target/*.jar /build/app.jar

# --- Etap 2: lekki obraz tylko do uruchamiania ---
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --create-home budget
COPY --from=build /build/app.jar /app/app.jar
USER budget
EXPOSE 8080
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -Duser.timezone=Europe/Warsaw"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]