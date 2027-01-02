FROM eclipse-temurin:21-jre
WORKDIR /app
RUN mkdir -p /var/lib/beam /run/beam-secrets && chown -R 10001:10001 /app /var/lib/beam /run/beam-secrets
COPY build/libs/beam-0.1.10.jar /app/beam.jar
USER 10001:10001
ENTRYPOINT ["java","-Ddebug=false","-Dtrace=false","-Dlogging.level.org.springframework=INFO","-jar","/app/beam.jar"]
