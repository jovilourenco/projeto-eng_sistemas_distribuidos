package br.engsistemasdistribuidos.reserva.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import br.engsistemasdistribuidos.reserva.client.impl.PagamentoClientImpl;
import br.engsistemasdistribuidos.reserva.model.MetodoPagamento;
import br.engsistemasdistribuidos.reserva.model.SimulacaoPagamento;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;

@SpringBootTest(
        classes = PagamentoClientTests.TestConfig.class,
        properties = {
                "pagamento.client.connect-timeout=300ms",
                "pagamento.client.read-timeout=1500ms",
                "resilience4j.circuitbreaker.instances.pagamentoClient.slidingWindowType=COUNT_BASED",
                "resilience4j.circuitbreaker.instances.pagamentoClient.slidingWindowSize=4",
                "resilience4j.circuitbreaker.instances.pagamentoClient.minimumNumberOfCalls=4",
                "resilience4j.circuitbreaker.instances.pagamentoClient.failureRateThreshold=50",
                "resilience4j.circuitbreaker.instances.pagamentoClient.waitDurationInOpenState=300ms",
                "resilience4j.circuitbreaker.instances.pagamentoClient.permittedNumberOfCallsInHalfOpenState=2",
                "resilience4j.circuitbreaker.instances.pagamentoClient.automaticTransitionFromOpenToHalfOpenEnabled=true"
        }
)
class PagamentoClientTests {

    @Configuration
    @EnableConfigurationProperties
    @ImportAutoConfiguration({
            AopAutoConfiguration.class,
            JacksonAutoConfiguration.class,
            HttpMessageConvertersAutoConfiguration.class,
            RestClientAutoConfiguration.class,
            CircuitBreakerAutoConfiguration.class
    })
    @Import({ PagamentoClientConfig.class, PagamentoClientImpl.class })
    static class TestConfig {
    }

    private static HttpServer server;
    private static int porta;
    private static final AtomicInteger chamadasRecebidas = new AtomicInteger(0);
    private static final AtomicReference<String> ultimaChaveRecebida = new AtomicReference<>();
    private static final AtomicReference<String> ultimoCorpoResolucao = new AtomicReference<>();
    private static volatile int statusSimulado = 200;
    private static volatile String statusTextoResolucao = "ANULADA";
    private static volatile long atrasoSimuladoMs = 0;

    @Autowired
    private PagamentoClient pagamentoClient;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @BeforeAll
    static void iniciarServidor() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        porta = server.getAddress().getPort();
        server.createContext("/pagamentos", PagamentoClientTests::tratarRequisicao);
        server.createContext("/pagamentos/resolver", PagamentoClientTests::tratarResolucao);
        server.start();
    }

    @AfterAll
    static void pararServidor() {
        if (server != null) {
            server.stop(0);
        }
    }

    @DynamicPropertySource
    static void configurarUrl(DynamicPropertyRegistry registry) {
        registry.add("pagamento.client.base-url", () -> "http://localhost:" + porta);
    }

    @BeforeEach
    void resetarEstado() {
        chamadasRecebidas.set(0);
        ultimaChaveRecebida.set(null);
        ultimoCorpoResolucao.set(null);
        statusSimulado = 200;
        statusTextoResolucao = "ANULADA";
        atrasoSimuladoMs = 0;
        circuitBreakerRegistry.circuitBreaker("pagamentoClient").reset();
    }

    private static void tratarRequisicao(HttpExchange exchange) throws IOException {
        chamadasRecebidas.incrementAndGet();
        ultimaChaveRecebida.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));

        if (atrasoSimuladoMs > 0) {
            try {
                Thread.sleep(atrasoSimuladoMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        UUID idPagamento = UUID.randomUUID();
        String statusTexto = switch (statusSimulado) {
            case 200 -> "APROVADO";
            case 402 -> "RECUSADO";
            case 409 -> "ANULADA";
            default -> "ERRO";
        };
        String json = String.format(
                "{\"id\":\"%s\",\"status\":\"%s\",\"chaveIdempotencia\":\"%s\"}",
                idPagamento, statusTexto, ultimaChaveRecebida.get()
        );
        enviarJson(exchange, statusSimulado, json);
    }

    private static void tratarResolucao(HttpExchange exchange) throws IOException {
        chamadasRecebidas.incrementAndGet();
        String corpo = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        ultimoCorpoResolucao.set(corpo);

        UUID idPagamento = UUID.randomUUID();
        String json = String.format(
                "{\"id\":\"%s\",\"status\":\"%s\"}",
                idPagamento, statusTextoResolucao
        );
        enviarJson(exchange, statusSimulado, json);
    }

    private static void enviarJson(HttpExchange exchange, int statusHttp, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(statusHttp, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Test
    void deveAprovarPagamentoEEnviarChaveDeIdempotenciaSemRetry() {
        var idCompra = UUID.randomUUID();

        var resultado = pagamentoClient.cobrar(
                idCompra, 1, new BigDecimal("150.00"), MetodoPagamento.PIX, SimulacaoPagamento.APROVAR
        );

        assertThat(resultado.status()).isEqualTo(StatusResultadoPagamento.APROVADO);
        assertThat(resultado.idPagamento()).isNotNull();
        assertThat(resultado.chaveIdempotencia()).isEqualTo(idCompra + ":1");
        assertThat(ultimaChaveRecebida.get()).isEqualTo(idCompra + ":1");
        assertThat(chamadasRecebidas.get()).isEqualTo(1);
    }

    @Test
    void deveTratarRecusa402SemAbrirCircuito() {
        statusSimulado = 402;
        var idCompra = UUID.randomUUID();
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("pagamentoClient");

        for (int tentativa = 1; tentativa <= 5; tentativa++) {
            var resultado = pagamentoClient.cobrar(
                    idCompra, tentativa, new BigDecimal("150.00"), MetodoPagamento.CARTAO_CREDITO, SimulacaoPagamento.RECUSAR
            );
            assertThat(resultado.status()).isEqualTo(StatusResultadoPagamento.RECUSADO);
        }

        assertThat(chamadasRecebidas.get()).isEqualTo(5);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void deveTratarConflito409ComoAnuladaSemAbrirCircuito() {
        statusSimulado = 409;
        var idCompra = UUID.randomUUID();
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("pagamentoClient");

        for (int tentativa = 1; tentativa <= 5; tentativa++) {
            var resultado = pagamentoClient.cobrar(
                    idCompra, tentativa, new BigDecimal("150.00"), MetodoPagamento.PIX, SimulacaoPagamento.APROVAR
            );
            assertThat(resultado.status()).isEqualTo(StatusResultadoPagamento.ANULADA);
            assertThat(resultado.idPagamento()).isNotNull();
            assertThat(resultado.chaveIdempotencia()).isEqualTo(idCompra + ":" + tentativa);
        }

        assertThat(chamadasRecebidas.get()).isEqualTo(5);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void deveAguardarPagamentoLentoDentroDoTimeoutEAprovar() {
        statusSimulado = 200;
        atrasoSimuladoMs = 400;
        var idCompra = UUID.randomUUID();

        long inicio = System.currentTimeMillis();
        var resultado = pagamentoClient.cobrar(
                idCompra, 1, new BigDecimal("200.00"), MetodoPagamento.BOLETO, SimulacaoPagamento.ATRASAR
        );
        long duracao = System.currentTimeMillis() - inicio;

        assertThat(resultado.status()).isEqualTo(StatusResultadoPagamento.APROVADO);
        assertThat(duracao).isGreaterThanOrEqualTo(350L);
        assertThat(chamadasRecebidas.get()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({
            "APROVADO,APROVADO",
            "RECUSADO,RECUSADO",
            "ANULADA,ANULADA"
    })
    void deveResolverTentativaDePagamentoComSucesso(String statusServidor, StatusResultadoPagamento esperado) {
        statusSimulado = 200;
        statusTextoResolucao = statusServidor;
        var idCompra = UUID.randomUUID();

        var resultado = pagamentoClient.resolver(idCompra, 3);

        assertThat(resultado.status()).isEqualTo(esperado);
        assertThat(resultado.idPagamento()).isNotNull();
        assertThat(resultado.chaveIdempotencia()).isEqualTo(idCompra + ":3");
        assertThat(ultimoCorpoResolucao.get()).contains(idCompra.toString(), "\"tentativa\":3");
        assertThat(chamadasRecebidas.get()).isEqualTo(1);
    }

    @Test
    void deveAbrirCircuitoQuandoResolverIndisponivelEAcionarFallback() {
        statusSimulado = 503;
        var idCompra = UUID.randomUUID();
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("pagamentoClient");

        for (int tentativa = 1; tentativa <= 4; tentativa++) {
            var resultado = pagamentoClient.resolver(idCompra, tentativa);
            assertThat(resultado.status()).isEqualTo(StatusResultadoPagamento.INDISPONIVEL);
            assertThat(resultado.chaveIdempotencia()).isEqualTo(idCompra + ":" + tentativa);
        }

        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int chamadasAntesDoBloqueio = chamadasRecebidas.get();

        var resultadoBloqueado = pagamentoClient.resolver(idCompra, 5);

        assertThat(resultadoBloqueado.status()).isEqualTo(StatusResultadoPagamento.INDISPONIVEL);
        assertThat(chamadasRecebidas.get()).isEqualTo(chamadasAntesDoBloqueio);
    }

    @Test
    void deveAbrirCircuitoQuandoIndisponivelResponderEmMenosDeUmSegundoEFecharAoRecuperar() throws InterruptedException {
        statusSimulado = 503;
        var idCompra = UUID.randomUUID();
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("pagamentoClient");

        // 4 falhas consecutivas abrem o circuito (minimumNumberOfCalls=4, failureRateThreshold=50)
        for (int i = 1; i <= 4; i++) {
            long inicio = System.currentTimeMillis();
            var resultado = pagamentoClient.cobrar(
                    idCompra, i, new BigDecimal("100.00"), MetodoPagamento.PIX, SimulacaoPagamento.APROVAR
            );
            long duracao = System.currentTimeMillis() - inicio;

            assertThat(resultado.status()).isEqualTo(StatusResultadoPagamento.INDISPONIVEL);
            assertThat(duracao).isLessThan(1000L);
        }

        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int chamadasAntesDoBloqueio = chamadasRecebidas.get();

        // Com o circuito aberto, a chamada nem chega ao servidor e responde imediatamente
        long inicioAberto = System.currentTimeMillis();
        var resultadoBloqueado = pagamentoClient.cobrar(
                idCompra, 5, new BigDecimal("100.00"), MetodoPagamento.PIX, SimulacaoPagamento.APROVAR
        );
        long duracaoAberto = System.currentTimeMillis() - inicioAberto;

        assertThat(resultadoBloqueado.status()).isEqualTo(StatusResultadoPagamento.INDISPONIVEL);
        assertThat(duracaoAberto).isLessThan(1000L);
        assertThat(chamadasRecebidas.get()).isEqualTo(chamadasAntesDoBloqueio);

        // Aguarda waitDurationInOpenState (300ms) para transição para HALF_OPEN e simula recuperação
        Thread.sleep(400);
        statusSimulado = 200;

        // 2 chamadas bem-sucedidas em HALF_OPEN fecham o circuito novamente
        for (int i = 6; i <= 7; i++) {
            var resultadoRecuperado = pagamentoClient.cobrar(
                    idCompra, i, new BigDecimal("100.00"), MetodoPagamento.PIX, SimulacaoPagamento.APROVAR
            );
            assertThat(resultadoRecuperado.status()).isEqualTo(StatusResultadoPagamento.APROVADO);
        }

        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}