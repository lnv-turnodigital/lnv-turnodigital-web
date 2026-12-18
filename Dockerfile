# Stage 1: Compilacion Java 21 LTS
FROM eclipse-temurin:21-jdk-jammy AS builder
WORKDIR /build

COPY src ./src
COPY lib ./lib

RUN mkdir -p out && \
    find src -name "*.java" > sources.txt && \
    javac -encoding UTF-8 -cp "lib/*" -d out @sources.txt

# Stage 2: Runtime ligero Java 21 + ZXing + Portales Web
FROM eclipse-temurin:21-jre-jammy
WORKDIR /app

COPY --from=builder /build/out ./out
COPY lib ./lib
COPY sql ./sql
COPY js ./js
COPY index.html pantalla.html intranet.html config.example.properties ./
COPY docker-entrypoint.sh ./

RUN sed -i 's/\r$//' /app/docker-entrypoint.sh && \
    chmod +x /app/docker-entrypoint.sh && \
    mkdir -p /app/qrs

EXPOSE 8080

ENTRYPOINT ["/app/docker-entrypoint.sh"]
