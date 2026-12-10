package br.engsistemasdistribuidos.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

// Limite baixo (1 por segundo, rajada de 2) para estourar rápido
@TestPropertySource(properties = {
        "gateway.rate-limit.por-segundo=1",
        "gateway.rate-limit.rajada=2"
})
class RateLimitGatewayTest extends GatewayTesteBase {

    @Test
    void acimaDoLimiteRetorna429ApenasParaAqueleUsuario() {
        String token = tokenUsuario(10);

        cliente.get().uri("/reservas/1").headers(h -> h.addAll(bearer(token))).exchange()
                .expectStatus().isOk();
        cliente.get().uri("/reservas/1").headers(h -> h.addAll(bearer(token))).exchange()
                .expectStatus().isOk();
        cliente.get().uri("/reservas/1").headers(h -> h.addAll(bearer(token))).exchange()
                .expectStatus().isEqualTo(429);

        // O limite é por usuário: outro usuário continua sendo atendido
        cliente.get().uri("/reservas/1").headers(h -> h.addAll(bearer(tokenUsuario(11)))).exchange()
                .expectStatus().isOk();
    }
}
