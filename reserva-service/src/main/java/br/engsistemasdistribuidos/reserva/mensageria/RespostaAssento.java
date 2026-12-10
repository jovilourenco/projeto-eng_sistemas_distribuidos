package br.engsistemasdistribuidos.reserva.mensageria;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Resposta do Serviço de Eventos e Assentos, conforme docs/mensageria.md. */
public record RespostaAssento(
        UUID idMensagem,
        UUID idComando,
        UUID idCompra,
        List<Integer> idAssentos,
        String tipo,
        List<ValorAssento> valores,
        Instant dataHora) {
}
