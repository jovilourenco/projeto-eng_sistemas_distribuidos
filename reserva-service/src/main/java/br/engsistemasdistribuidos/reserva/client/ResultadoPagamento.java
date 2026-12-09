package br.engsistemasdistribuidos.reserva.client;

import java.util.UUID;

public record ResultadoPagamento(
        StatusResultadoPagamento status,
        UUID idPagamento,
        String chaveIdempotencia,
        String mensagem
) {
    public static ResultadoPagamento aprovado(UUID idPagamento, String chaveIdempotencia) {
        return new ResultadoPagamento(StatusResultadoPagamento.APROVADO, idPagamento, chaveIdempotencia, null);
    }

    public static ResultadoPagamento recusado(UUID idPagamento, String chaveIdempotencia) {
        return new ResultadoPagamento(StatusResultadoPagamento.RECUSADO, idPagamento, chaveIdempotencia,
                "Pagamento recusado pelo provedor.");
    }

    public static ResultadoPagamento anulada(UUID idPagamento, String chaveIdempotencia) {
        return new ResultadoPagamento(StatusResultadoPagamento.ANULADA, idPagamento, chaveIdempotencia,
                "Tentativa de pagamento anulada.");
    }

    public static ResultadoPagamento indisponivel(String chaveIdempotencia, String mensagem) {
        return new ResultadoPagamento(StatusResultadoPagamento.INDISPONIVEL, null, chaveIdempotencia, mensagem);
    }
}