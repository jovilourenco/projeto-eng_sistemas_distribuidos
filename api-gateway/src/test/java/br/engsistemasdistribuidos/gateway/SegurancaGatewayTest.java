package br.engsistemasdistribuidos.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class SegurancaGatewayTest extends GatewayTesteBase {

    @Test
    void semTokenRetorna401() {
        cliente.get().uri("/reservas/1").exchange()
                .expectStatus().isUnauthorized();
        assertThat(ULTIMOS_CABECALHOS.get()).isNull();
    }

    @Test
    void tokenAssinadoPorOutraChaveRetorna401() {
        String token = token(Map.of("id_usuario", 1, "realm_access", Map.of("roles", List.of("USUARIO"))),
                gerarChaves());

        cliente.get().uri("/reservas/1").headers(h -> h.addAll(bearer(token))).exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void tokenDeOutroIssuerRetorna401() {
        String token = token(Map.of("iss", "http://outro/realms/x", "id_usuario", 1,
                "realm_access", Map.of("roles", List.of("USUARIO"))), CHAVES);

        cliente.get().uri("/reservas/1").headers(h -> h.addAll(bearer(token))).exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void tokenSemIdUsuarioRetorna401() {
        String token = token(Map.of("realm_access", Map.of("roles", List.of("USUARIO"))), CHAVES);

        cliente.get().uri("/reservas/1").headers(h -> h.addAll(bearer(token))).exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void usuarioNaoPodeCriarEventoRetorna403() {
        cliente.post().uri("/eventos").headers(h -> h.addAll(bearer(tokenUsuario(1)))).exchange()
                .expectStatus().isForbidden();
        assertThat(ULTIMOS_CABECALHOS.get()).isNull();
    }

    @Test
    void usuarioNaoPodeAlterarAssentoRetorna403() {
        cliente.put().uri("/eventos/1/assentos/2").headers(h -> h.addAll(bearer(tokenUsuario(1)))).exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void tokenSemPapelRetorna403() {
        String token = token(Map.of("id_usuario", 1), CHAVES);

        cliente.get().uri("/reservas/1").headers(h -> h.addAll(bearer(token))).exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void rotaNaoExpostaRetorna403() {
        cliente.get().uri("/pagamentos/1").headers(h -> h.addAll(bearer(tokenUsuario(1)))).exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void gestorCriaEventoERepassaOsCabecalhos() {
        cliente.post().uri("/eventos").headers(h -> h.addAll(bearer(tokenGestor(2)))).exchange()
                .expectStatus().isOk();

        assertThat(cabecalhoRecebido("X-Usuario-Id")).isEqualTo("2");
        assertThat(cabecalhoRecebido("X-Usuario-Perfil")).isEqualTo("GESTOR_EVENTO");
    }

    @Test
    void usuarioConsultaEventos() {
        cliente.get().uri("/eventos/1/assentos").headers(h -> h.addAll(bearer(tokenUsuario(1)))).exchange()
                .expectStatus().isOk();

        assertThat(cabecalhoRecebido("X-Usuario-Id")).isEqualTo("1");
        assertThat(cabecalhoRecebido("X-Usuario-Perfil")).isEqualTo("USUARIO");
    }

    @Test
    void cabecalhosEnviadosPeloClienteSaoSubstituidosPelosDoToken() {
        cliente.post().uri("/reservas")
                .headers(h -> h.addAll(bearer(tokenUsuario(1))))
                .header("X-Usuario-Id", "99")
                .header("X-Usuario-Perfil", "GESTOR_EVENTO")
                .exchange()
                .expectStatus().isOk();

        assertThat(cabecalhoRecebido("X-Usuario-Id")).isEqualTo("1");
        assertThat(cabecalhoRecebido("X-Usuario-Perfil")).isEqualTo("USUARIO");
    }

    @Test
    void ingressosVaoParaOReservas() {
        cliente.get().uri("/ingressos/meus").headers(h -> h.addAll(bearer(tokenUsuario(3)))).exchange()
                .expectStatus().isOk();

        assertThat(cabecalhoRecebido("X-Usuario-Id")).isEqualTo("3");
    }

    @Test
    void healthSemToken() {
        cliente.get().uri("/actuator/health").exchange()
                .expectStatus().isOk();
    }
}
