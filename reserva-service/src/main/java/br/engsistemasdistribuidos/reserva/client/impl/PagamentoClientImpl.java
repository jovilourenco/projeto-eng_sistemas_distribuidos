package br.engsistemasdistribuidos.reserva.client.impl;

import java.math.BigDecimal;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import br.engsistemasdistribuidos.reserva.client.PagamentoClient;
import br.engsistemasdistribuidos.reserva.client.PagamentoClientRequest;
import br.engsistemasdistribuidos.reserva.client.PagamentoClientResponse;
import br.engsistemasdistribuidos.reserva.client.ResultadoPagamento;
import br.engsistemasdistribuidos.reserva.model.MetodoPagamento;
import br.engsistemasdistribuidos.reserva.model.SimulacaoPagamento;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;

@Service
public class PagamentoClientImpl implements PagamentoClient {

    private static final Logger log = LoggerFactory.getLogger(PagamentoClientImpl.class);

    private final RestClient pagamentoRestClient;

    public PagamentoClientImpl(RestClient pagamentoRestClient) {
        this.pagamentoRestClient = pagamentoRestClient;
    }

    @Override
    @CircuitBreaker(name = "pagamentoClient", fallbackMethod = "pagamentoIndisponivelFallback")
    public ResultadoPagamento cobrar(
            UUID idCompra,
            int tentativa,
            BigDecimal valor,
            MetodoPagamento metodo,
            SimulacaoPagamento simulacao) {

        String chaveIdempotencia = montarChaveIdempotencia(idCompra, tentativa);
        SimulacaoPagamento simulacaoEfetiva = simulacao == null ? SimulacaoPagamento.APROVAR : simulacao;
        PagamentoClientRequest body = new PagamentoClientRequest(
                idCompra, tentativa, valor, metodo, simulacaoEfetiva
        );

        return pagamentoRestClient.post()
                .uri("/pagamentos")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", chaveIdempotencia)
                .body(body)
                .exchange((request, response) -> {
                    HttpStatusCode status = response.getStatusCode();

                    if (status.isSameCodeAs(HttpStatus.OK)) {
                        PagamentoClientResponse payload = response.bodyTo(PagamentoClientResponse.class);
                        UUID idPagamento = payload != null ? payload.id() : null;
                        return ResultadoPagamento.aprovado(idPagamento, chaveIdempotencia);
                    }

                    if (status.isSameCodeAs(HttpStatus.PAYMENT_REQUIRED)) {
                        PagamentoClientResponse payload = response.bodyTo(PagamentoClientResponse.class);
                        UUID idPagamento = payload != null ? payload.id() : null;
                        return ResultadoPagamento.recusado(idPagamento, chaveIdempotencia);
                    }

                    throw new IllegalStateException(
                            "Resposta inesperada do serviço de pagamentos: HTTP " + status.value()
                    );
                });
    }

    public ResultadoPagamento pagamentoIndisponivelFallback(
            UUID idCompra,
            int tentativa,
            BigDecimal valor,
            MetodoPagamento metodo,
            SimulacaoPagamento simulacao,
            Throwable causa) {

        String chaveIdempotencia = montarChaveIdempotencia(idCompra, tentativa);
        log.warn("Fallback acionado para pagamento {} (motivo: {})", chaveIdempotencia, causa.getMessage());
        return ResultadoPagamento.indisponivel(
                chaveIdempotencia,
                "Serviço de pagamentos temporariamente indisponível."
        );
    }

    public static String montarChaveIdempotencia(UUID idCompra, int tentativa) {
        return idCompra + ":" + tentativa;
    }
}