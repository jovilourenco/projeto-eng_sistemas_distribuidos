package br.engsistemasdistribuidos.reserva.service.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import br.engsistemasdistribuidos.reserva.mensageria.MensageriaConfig;
import br.engsistemasdistribuidos.reserva.mensageria.OutboxPublicador;
import br.engsistemasdistribuidos.reserva.model.OutboxEvent;

@ExtendWith(MockitoExtension.class)
class OutboxPublicadorTests {

    private static final String PAYLOAD =
            "{\"idMensagem\":\"5f0c2a8e-8d1b-4a5e-9b7a-3c2d1e0f9a11\",\"idAssentos\":[7,8]}";

    @Mock
    private RabbitTemplate rabbitTemplate;

    private OutboxPublicador publicador;
    private OutboxEvent evento;

    @BeforeEach
    void preparar() {
        publicador = new OutboxPublicador(rabbitTemplate, 200);
        evento = new OutboxEvent("RESERVA", UUID.randomUUID().toString(), "assento.reservar", PAYLOAD);
        evento.setId(UUID.randomUUID());
    }

    @Test
    void publicaOPayloadComoJsonPersistenteNoExchangeDeComandos() {
        brokerResponde(true, false);

        assertThat(publicador.publicar(evento)).isTrue();

        ArgumentCaptor<Message> mensagem = ArgumentCaptor.forClass(Message.class);
        ArgumentCaptor<CorrelationData> correlacao = ArgumentCaptor.forClass(CorrelationData.class);
        verify(rabbitTemplate).send(eq(MensageriaConfig.EXCHANGE_COMANDOS), eq("assento.reservar"),
                mensagem.capture(), correlacao.capture());

        MessageProperties propriedades = mensagem.getValue().getMessageProperties();
        assertThat(propriedades.getContentType()).isEqualTo("application/json");
        assertThat(propriedades.getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(propriedades.getMessageId()).isEqualTo(evento.getId().toString());
        assertThat(new String(mensagem.getValue().getBody(), StandardCharsets.UTF_8)).isEqualTo(PAYLOAD);
        assertThat(correlacao.getValue().getId()).isEqualTo(evento.getId().toString());
    }

    @Test
    void nackDoBroker_retornaFalse() {
        brokerResponde(false, false);

        assertThat(publicador.publicar(evento)).isFalse();
    }

    @Test
    void mensagemNaoRoteada_retornaFalseMesmoComAck() {
        brokerResponde(true, true);

        assertThat(publicador.publicar(evento)).isFalse();
    }

    @Test
    void semConfirmacaoNoPrazo_retornaFalse() {
        // O mock não completa a confirmação: o prazo de 200 ms se esgota.
        assertThat(publicador.publicar(evento)).isFalse();
    }

    @Test
    void brokerInacessivel_propagaAExcecao() {
        doThrow(new AmqpConnectException(new java.net.ConnectException("Connection refused")))
                .when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        assertThatThrownBy(() -> publicador.publicar(evento)).isInstanceOf(AmqpConnectException.class);
    }

    // Simula a resposta do broker: confirma (ou recusa) e, se pedido, devolve a mensagem como não roteada.
    private void brokerResponde(boolean ack, boolean devolvida) {
        doAnswer(invocacao -> {
            Message mensagem = invocacao.getArgument(2);
            CorrelationData correlacao = invocacao.getArgument(3);
            if (devolvida) {
                correlacao.setReturned(new ReturnedMessage(mensagem, 312, "NO_ROUTE",
                        invocacao.getArgument(0), invocacao.getArgument(1)));
            }
            correlacao.getFuture().complete(new CorrelationData.Confirm(ack, ack ? null : "nack"));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
    }
}
