package br.engsistemasdistribuidos.reserva.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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

        var adapter = new PagamentoGatewayHttpAdapter(cliente);

        assertThat(adapter.cobrar(compra + ":2", cobranca)).isEqualTo(PagamentoGateway.Resultado.DESCONHECIDO);
    }

    @Test
    void cobrarTraduzAnuladaDiretamente() {
        PagamentoClient cliente = mock(PagamentoClient.class);
        UUID compra = UUID.randomUUID();
        var cobranca = new PagamentoGateway.Cobranca(compra, 1, new BigDecimal("50.00"),
                MetodoPagamento.PIX, SimulacaoPagamento.APROVAR);
        when(cliente.cobrar(compra, 1, cobranca.valor(), cobranca.metodo(), cobranca.simulacao()))
                .thenReturn(ResultadoPagamento.anulada(UUID.randomUUID(), compra + ":1"));

        var adapter = new PagamentoGatewayHttpAdapter(cliente);

        assertThat(adapter.cobrar(compra + ":1", cobranca)).isEqualTo(PagamentoGateway.Resultado.ANULADA);
    }

    @Test
    void resolverEnviaChaveDaTentativaETraduzAnulada() {
        PagamentoClient cliente = mock(PagamentoClient.class);
        UUID compra = UUID.randomUUID();
        when(cliente.resolver(compra, 3))
                .thenReturn(ResultadoPagamento.anulada(UUID.randomUUID(), compra + ":3"));

        var adapter = new PagamentoGatewayHttpAdapter(cliente);

        assertThat(adapter.resolver(compra + ":3")).isEqualTo(PagamentoGateway.Resultado.ANULADA);
        verify(cliente).resolver(compra, 3);
    }

    @ParameterizedTest
    @CsvSource({
            "APROVADO,APROVADO",
            "RECUSADO,RECUSADO",
            "ANULADA,ANULADA",
            "INDISPONIVEL,DESCONHECIDO"
    })
    void resolverTraduzResultadoDoCliente(StatusResultadoPagamento status, PagamentoGateway.Resultado esperado) {
        PagamentoClient cliente = mock(PagamentoClient.class);
        UUID compra = UUID.randomUUID();
        String chave = compra + ":1";
        var retorno = switch (status) {
            case APROVADO -> ResultadoPagamento.aprovado(UUID.randomUUID(), chave);
            case RECUSADO -> ResultadoPagamento.recusado(UUID.randomUUID(), chave);
            case ANULADA -> ResultadoPagamento.anulada(UUID.randomUUID(), chave);
            case INDISPONIVEL -> ResultadoPagamento.indisponivel(chave, "indisponível");
        };
        when(cliente.resolver(compra, 1)).thenReturn(retorno);

        var adapter = new PagamentoGatewayHttpAdapter(cliente);

        assertThat(adapter.resolver(chave)).isEqualTo(esperado);
        verify(cliente).resolver(compra, 1);
    }
}