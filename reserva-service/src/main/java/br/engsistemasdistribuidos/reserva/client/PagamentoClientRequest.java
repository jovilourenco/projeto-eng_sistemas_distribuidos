package br.engsistemasdistribuidos.reserva.client;

import java.math.BigDecimal;
import java.util.UUID;

import br.engsistemasdistribuidos.reserva.model.MetodoPagamento;
import br.engsistemasdistribuidos.reserva.model.SimulacaoPagamento;

public record PagamentoClientRequest(
        UUID idCompra,
        Integer tentativa,
        BigDecimal valor,
        MetodoPagamento metodo,
        SimulacaoPagamento simulacao
) {
}