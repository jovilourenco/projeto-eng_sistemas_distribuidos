# 1ª etapa: compila o serviço (os testes rodam no CI, não no build da imagem)
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B clean package -Dmaven.test.skip=true

# 2ª etapa: imagem final, só com o Java e o .jar, executada por um usuário sem privilégios
FROM eclipse-temurin:17-jre
RUN groupadd --system app && useradd --system --gid app --no-create-home app
WORKDIR /app
COPY --from=build --chown=app:app /app/target/*.jar app.jar
USER app
ENV SERVER_PORT=8082
EXPOSE 8082
# Saudável quando a porta HTTP do serviço aceita conexões
HEALTHCHECK --interval=15s --timeout=3s --start-period=60s --retries=3 \
  CMD bash -c ': > /dev/tcp/127.0.0.1/$SERVER_PORT' || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
