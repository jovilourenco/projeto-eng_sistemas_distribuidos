package br.engsistemasdistribuidos.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

// Perfil de teste do kit de avaliação (ADR-006): sem JWT, os cabeçalhos do cliente seguem para os serviços
@TestPropertySource(properties = "gateway.seguranca.habilitada=false")
class AutenticacaoDesligadaGatewayTest extends GatewayTesteBase {

    @Test
    void semTokenRepassaOsCabecalhosDoCliente() {
        cliente.post().uri("/reservas")
                .header("X-Usuario-Id", "123")
                .header("X-Usuario-Perfil", "USUARIO")
                .exchange()
                .expectStatus().isOk();

        assertThat(cabecalhoRecebido("X-Usuario-Id")).isEqualTo("123");
        assertThat(cabecalhoRecebido("X-Usuario-Perfil")).isEqualTo("USUARIO");
    }

    @Test
    void escritaEmEventosSemToken() {
        cliente.post().uri("/eventos").exchange()
                .expectStatus().isOk();
    }
}
