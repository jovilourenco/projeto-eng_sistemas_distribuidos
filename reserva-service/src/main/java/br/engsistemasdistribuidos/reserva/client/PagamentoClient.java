package br.engsistemasdistribuidos.reserva.client;

import java.math.BigDecimal;
import java.util.UUID;

import br.engsistemasdistribuidos.reserva.model.MetodoPagamento;
import br.engsistemasdistribuidos.reserva.model.SimulacaoPagamento;

public interface PagamentoClient {

    ResultadoPagamento cobrar(
            UUID idCompra,
            int tentativa,
            BigDecimal valor,
            MetodoPagamento metodo,
            SimulacaoPagamento simulacao
    );

    ResultadoPagamento resolver(UUID idCompra, int tentativa);
}