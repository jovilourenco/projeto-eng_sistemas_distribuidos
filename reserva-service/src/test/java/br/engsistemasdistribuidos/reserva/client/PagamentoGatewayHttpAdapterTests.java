package br.engsistemasdistribuidos.reserva.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import br.engsistemasdistribuidos.reserva.model.MetodoPagamento;
import br.engsistemasdistribuidos.reserva.model.SimulacaoPagamento;
import br.engsistemasdistribuidos.reserva.service.PagamentoGateway;

class PagamentoGatewayHttpAdapterTests {

    @Test
    void cobrarUsaClienteDaIssue51EConservaTentativaDesconhecida() {
        PagamentoClient cliente = mock(PagamentoClient.class);
        UUID compra = UUID.randomUUID();
        var cobranca = new PagamentoGateway.Cobranca(compra, 2, new BigDecimal("25.00"),
                MetodoPagamento.PIX, SimulacaoPagamento.APROVAR);
        when(cliente.cobrar(compra, 2, cobranca.valor(), cobranca.metodo(), cobranca.simulacao()))
                .thenReturn(ResultadoPagamento.indisponivel(compra + ":2", "timeout"));

        var adapter = new PagamentoGatewayHttpAdapter(cliente, RestClient.create());

        assertThat(adapter.cobrar(compra + ":2", cobranca)).isEqualTo(PagamentoGateway.Resultado.DESCONHECIDO);
    }

    @Test
    void resolverEnviaChaveDaTentativaETraduzAnulada() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://pagamentos.test");
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
        UUID compra = UUID.randomUUID();
        servidor.expect(requestTo("http://pagamentos.test/pagamentos/resolver"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"idCompra\":\"" + compra + "\",\"tentativa\":3}"))
                .andRespond(withSuccess("{\"status\":\"ANULADA\"}", MediaType.APPLICATION_JSON));

        var adapter = new PagamentoGatewayHttpAdapter(mock(PagamentoClient.class), builder.build());

        assertThat(adapter.resolver(compra + ":3")).isEqualTo(PagamentoGateway.Resultado.ANULADA);
        servidor.verify();
    }

    @ParameterizedTest
    @CsvSource({"APROVADO,APROVADO", "RECUSADO,RECUSADO"})
    void resolverTraduzResultadoDeCobrancaExistente(String status, PagamentoGateway.Resultado esperado) {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://pagamentos.test");
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();
        servidor.expect(requestTo("http://pagamentos.test/pagamentos/resolver"))
                .andRespond(withSuccess("{\"status\":\"" + status + "\"}", MediaType.APPLICATION_JSON));

        var adapter = new PagamentoGatewayHttpAdapter(mock(PagamentoClient.class), builder.build());

        assertThat(adapter.resolver(UUID.randomUUID() + ":1")).isEqualTo(esperado);
        servidor.verify();
    }
}
