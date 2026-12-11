package br.engsistemasdistribuidos.reserva.client;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import br.engsistemasdistribuidos.reserva.model.MetodoPagamento;

public record PagamentoClientResponse(
        UUID id,
        UUID idCompra,
        Integer tentativa,
        BigDecimal valor,
        String status,
        MetodoPagamento metodo,
        String chaveIdempotencia,
        LocalDateTime dataCriacao
) {
}