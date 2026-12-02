package br.engsistemasdistribuidos.reserva.service;

import java.math.BigDecimal;
import java.util.UUID;

import br.engsistemasdistribuidos.reserva.model.MetodoPagamento;
import br.engsistemasdistribuidos.reserva.model.SimulacaoPagamento;

/** Contrato local; a integração HTTP é responsabilidade do adaptador da issue #48. */
public interface PagamentoGateway {

    enum Resultado { APROVADO, RECUSADO, ANULADA, SEM_COBRANCA, DESCONHECIDO }

    record Cobranca(UUID idCompra, int numeroTentativa, BigDecimal valor,
                    MetodoPagamento metodo, SimulacaoPagamento simulacao) { }

    Resultado cobrar(String chaveTentativa, Cobranca cobranca);

    Resultado resolver(String chaveTentativa);
}
