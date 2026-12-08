package br.engsistemasdistribuidos.reserva.client;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import br.engsistemasdistribuidos.reserva.service.PagamentoGateway;

/** Liga o cliente HTTP da issue #51 ao contrato de estados da SAGA da issue #50. */
@Component
public class PagamentoGatewayHttpAdapter implements PagamentoGateway {

    private final PagamentoClient pagamentoClient;
    private final RestClient pagamentoRestClient;

    public PagamentoGatewayHttpAdapter(PagamentoClient pagamentoClient, RestClient pagamentoRestClient) {
        this.pagamentoClient = pagamentoClient;
        this.pagamentoRestClient = pagamentoRestClient;
    }

    @Override
    public Resultado cobrar(String chaveTentativa, Cobranca cobranca) {
        String chaveEsperada = cobranca.idCompra() + ":" + cobranca.numeroTentativa();
        if (!chaveEsperada.equals(chaveTentativa)) {
            throw new IllegalArgumentException("Chave da tentativa diverge da cobrança");
        }
        ResultadoPagamento resultado = pagamentoClient.cobrar(cobranca.idCompra(), cobranca.numeroTentativa(),
                cobranca.valor(), cobranca.metodo(), cobranca.simulacao());
        if (resultado == null || resultado.status() == null) {
            return Resultado.DESCONHECIDO;
        }
        return switch (resultado.status()) {
            case APROVADO -> Resultado.APROVADO;
            case RECUSADO -> Resultado.RECUSADO;
            // O cliente da #51 também devolve INDISPONIVEL para timeout ou HTTP 409. Não há prova de que
            // a cobrança não ocorreu; a SAGA consulta ou anula a mesma chave pela operação resolver.
            case INDISPONIVEL -> Resultado.DESCONHECIDO;
        };
    }

    @Override
    public Resultado resolver(String chaveTentativa) {
        int separador = chaveTentativa.lastIndexOf(':');
        if (separador < 1) {
            throw new IllegalArgumentException("Chave da tentativa inválida");
        }
        UUID idCompra = UUID.fromString(chaveTentativa.substring(0, separador));
        int tentativa = Integer.parseInt(chaveTentativa.substring(separador + 1));
        if (tentativa < 1) {
            throw new IllegalArgumentException("Número da tentativa inválido");
        }

        PagamentoClientResponse resposta = pagamentoRestClient.post()
                .uri("/pagamentos/resolver")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ResolucaoRequest(idCompra, tentativa))
                .exchange((request, response) -> {
                    if (!response.getStatusCode().isSameCodeAs(HttpStatus.OK)) {
                        throw new IllegalStateException("Falha ao resolver tentativa de pagamento: HTTP "
                                + response.getStatusCode().value());
                    }
                    return response.bodyTo(PagamentoClientResponse.class);
                });
        if (resposta == null || resposta.status() == null) {
            throw new IllegalStateException("Resposta vazia ao resolver tentativa de pagamento");
        }
        return switch (resposta.status()) {
            case "APROVADO" -> Resultado.APROVADO;
            case "RECUSADO" -> Resultado.RECUSADO;
            case "ANULADA" -> Resultado.ANULADA;
            default -> throw new IllegalStateException("Estado de pagamento desconhecido: " + resposta.status());
        };
    }

    private record ResolucaoRequest(UUID idCompra, int tentativa) { }
}
