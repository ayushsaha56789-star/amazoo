# The server of the shop, without the parts that only a laptop needs.
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /src
COPY backend/.mvn .mvn
COPY backend/mvnw backend/pom.xml ./
RUN apt-get update && apt-get install -y --no-install-recommends unzip && chmod +x mvnw
COPY backend/src src
RUN ./mvnw -q -B -DskipTests package

FROM eclipse-temurin:21-jre-noble
RUN useradd --system --uid 10001 shop && mkdir -p /media && chown shop /media
WORKDIR /app
COPY --from=build /src/target/shop-backend-server.jar shop.jar
USER shop
ENV SHOP_MEDIA_FOLDER=/media
VOLUME /media
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "shop.jar"]
