package br.engsistemasdistribuidos.reserva.service;

import br.engsistemasdistribuidos.reserva.mensageria.RespostaAssento;

/** Aplica as respostas dos comandos de assento à compra da SAGA. */
public interface RespostaAssentoService {

    void processar(RespostaAssento resposta);
}
