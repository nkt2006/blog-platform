FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S blog && adduser -S -G blog blog
WORKDIR /app
COPY target/blog-platform-backend-1.0.0.jar /app/app.jar
USER blog
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
