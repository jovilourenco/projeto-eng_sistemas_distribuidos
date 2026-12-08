package br.engsistemasdistribuidos.gateway;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;

/**
 * Base dos testes do gateway: Redis real (Testcontainers), um serviço falso que guarda os cabeçalhos
 * recebidos e tokens assinados por uma chave RSA gerada aqui, no lugar do Keycloak.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(GatewayTesteBase.DecoderDeTeste.class)
abstract class GatewayTesteBase {

    static final String ISSUER = "http://keycloak-teste/realms/ticketflow";
    static final KeyPair CHAVES = gerarChaves();

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7").withExposedPorts(6379);

    // Serviço falso no lugar do Eventos e do Reservas: responde 200 e guarda os cabeçalhos da última requisição
    static final AtomicReference<Headers> ULTIMOS_CABECALHOS = new AtomicReference<>();
    static final HttpServer SERVICO = iniciarServico();

    @Autowired
    WebTestClient cliente;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry registry) {
        String url = "http://localhost:" + SERVICO.getAddress().getPort();
        registry.add("EVENTO_ASSENTO_SERVICE_URL", () -> url);
        registry.add("RESERVA_SERVICE_URL", () -> url);
    }

    @BeforeEach
    void limparCabecalhos() {
        ULTIMOS_CABECALHOS.set(null);
    }


    String cabecalhoRecebido(String nome) {
        Headers cabecalhos = ULTIMOS_CABECALHOS.get();
        return cabecalhos == null ? null : cabecalhos.getFirst(nome);
    }

    static String tokenUsuario(int id) {
        return token(Map.of("id_usuario", id, "realm_access", Map.of("roles", List.of("USUARIO"))), CHAVES);
    }

    static String tokenGestor(int id) {
        return token(Map.of("id_usuario", id, "realm_access", Map.of("roles", List.of("GESTOR_EVENTO"))), CHAVES);
    }

    static String token(Map<String, Object> claims, KeyPair chaves) {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject("3f1c2a52-0000-0000-0000-000000000000")
                .issueTime(new Date())
                .expirationTime(Date.from(Instant.now().plusSeconds(300)));
        claims.forEach(builder::claim);
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), builder.build());
            jwt.sign(new RSASSASigner((RSAPrivateKey) chaves.getPrivate()));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    static HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    static KeyPair gerarChaves() {
        try {
            KeyPairGenerator gerador = KeyPairGenerator.getInstance("RSA");
            gerador.initialize(2048);
            return gerador.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer iniciarServico() {
        try {
            HttpServer servidor = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            servidor.createContext("/", troca -> {
                ULTIMOS_CABECALHOS.set(troca.getRequestHeaders());
                byte[] corpo = "{}".getBytes(StandardCharsets.UTF_8);
                troca.getResponseHeaders().add("Content-Type", "application/json");
                troca.sendResponseHeaders(200, corpo.length);
                troca.getResponseBody().write(corpo);
                troca.close();
            });
            servidor.start();
            return servidor;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Valida os tokens com a chave pública de teste (no lugar do jwk-set-uri do Keycloak), conferindo o issuer. */
    @TestConfiguration
    static class DecoderDeTeste {

        @Bean
        ReactiveJwtDecoder jwtDecoder() {
            NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder
                    .withPublicKey((RSAPublicKey) CHAVES.getPublic()).build();
            decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
            return decoder;
        }
    }
}
