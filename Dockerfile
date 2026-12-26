# Etapa 1: compila o JAR com Java 21 e Maven 3.9.
FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn --batch-mode --no-transfer-progress dependency:go-offline
COPY src ./src
# Os testes são executados em 'mvn verify' no CI, antes de construir a imagem.
RUN mvn --batch-mode --no-transfer-progress -DskipTests package

# Etapa 2: imagem de execução menor; não inclui Maven nem código-fonte.
FROM eclipse-temurin:21-jre-jammy
# Metadados OCI ligam a imagem ao código e à versão verificada pelo CI.
ARG STOCKFLOW_VERSION=1.0.0
ARG STOCKFLOW_REVISION=local
LABEL org.opencontainers.image.title="StockFlow" \
      org.opencontainers.image.source="https://github.com/Jamersom-silva/StockFlow" \
      org.opencontainers.image.version="$STOCKFLOW_VERSION" \
      org.opencontainers.image.revision="$STOCKFLOW_REVISION" \
      org.opencontainers.image.licenses="MIT"
WORKDIR /app
RUN groupadd --system --gid 10001 stockflow \
    && useradd --system --uid 10001 --gid 10001 --no-create-home stockflow \
    && mkdir -p /app/keys /app/images && chown 10001:10001 /app/keys /app/images && chmod 700 /app/keys /app/images
COPY --from=build --chown=10001:10001 /build/target/stockflow.jar /app/stockflow.jar

# Executar sem privilégios de root; porta externa é definida no Compose.
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/stockflow.jar"]
