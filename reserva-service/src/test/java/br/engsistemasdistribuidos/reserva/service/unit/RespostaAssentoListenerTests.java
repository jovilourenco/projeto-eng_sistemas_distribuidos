package br.engsistemasdistribuidos.reserva.service.unit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import br.engsistemasdistribuidos.reserva.mensageria.RespostaAssento;
import br.engsistemasdistribuidos.reserva.mensageria.RespostaAssentoListener;
import br.engsistemasdistribuidos.reserva.service.RespostaAssentoService;

import static org.mockito.Mockito.mock;

class RespostaAssentoListenerTests {

    private final RespostaAssentoService service = mock(RespostaAssentoService.class);
    private final RespostaAssentoListener listener = new RespostaAssentoListener(service);

    @Test
    void respostaValida_eProcessadaPeloOrquestrador() {
        RespostaAssento resposta = resposta("assento.liberado");

        listener.receber(resposta, "assento.liberado");

        verify(service).processar(resposta);
    }

    @Test
    void tipoDivergente_daRoutingKeyVaiParaFilaDeMensagensMortas() {
        RespostaAssento resposta = resposta("assento.vendido");

        assertThatThrownBy(() -> listener.receber(resposta, "assento.liberado"))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(service, never()).processar(resposta);
    }

    private static RespostaAssento resposta(String tipo) {
        return new RespostaAssento(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                List.of(10), tipo, null, Instant.now());
    }
}
