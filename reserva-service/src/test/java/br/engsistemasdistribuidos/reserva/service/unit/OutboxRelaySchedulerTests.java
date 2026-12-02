package br.engsistemasdistribuidos.reserva.service.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;
import br.engsistemasdistribuidos.reserva.scheduler.OutboxRelayScheduler;

@ExtendWith(MockitoExtension.class)
public class OutboxRelaySchedulerTests {

    @Mock
    private OutboxEventRepository outboxRepository;

    @Mock
    private RabbitTemplate rabbitTemplate;

    @InjectMocks
    private OutboxRelayScheduler scheduler;

    @Test
    void testProcessarOutboxComSucesso() {
        var id = UUID.randomUUID();
        var agora = LocalDateTime.now();

        var evento = new OutboxEvent();
        evento.setId(id);
        evento.setAgregadoTipo("INGRESSO");
        evento.setAgregadoId("999");
        evento.setTipoEvento("RESERVA_CRIADA");
        evento.setPayload("{\"idIngresso\": 999}");
        evento.setProcessado(false);
        evento.setDataCriacao(agora);

        when(outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc()).thenReturn(List.of(evento));
        when(outboxRepository.save(evento)).thenReturn(evento);
        doAnswer(chamada -> {
            CorrelationData confirmacao = chamada.getArgument(3);
            confirmacao.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        scheduler.processarOutbox();

        ArgumentCaptor<Message> mensagem = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("ticketflow.assento"), eq("RESERVA_CRIADA"),
                mensagem.capture(), any(CorrelationData.class));
        assertThat(new String(mensagem.getValue().getBody(), StandardCharsets.UTF_8))
                .isEqualTo("{\"idIngresso\": 999}");
        assertThat(mensagem.getValue().getMessageProperties().getContentType())
                .isEqualTo(MessageProperties.CONTENT_TYPE_JSON);
        assertThat(mensagem.getValue().getMessageProperties().getDeliveryMode())
                .isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(evento.getId()).isEqualTo(id);
        assertThat(evento.getAgregadoTipo()).isEqualTo("INGRESSO");
        assertThat(evento.getAgregadoId()).isEqualTo("999");
        assertThat(evento.getTipoEvento()).isEqualTo("RESERVA_CRIADA");
        assertThat(evento.getPayload()).isEqualTo("{\"idIngresso\": 999}");
        assertThat(evento.getDataCriacao()).isEqualTo(agora);
        assertThat(evento.isProcessado()).isTrue();

        verify(outboxRepository).findByProcessadoFalseOrderByDataCriacaoAsc();
        verify(outboxRepository).save(evento);
    }

    @Test
    void testNaoProcessarOutboxQuandoListaEstiverVazia() {
        when(outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc()).thenReturn(Collections.emptyList());

        scheduler.processarOutbox();

        verify(outboxRepository).findByProcessadoFalseOrderByDataCriacaoAsc();
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void testCapturarErroQuandoFalharAoSalvarEventoNoOutbox() {
        var evento = new OutboxEvent("INGRESSO", "999", "RESERVA_CRIADA", "{\"idIngresso\": 999}");
        evento.setId(UUID.randomUUID());

        when(outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc()).thenReturn(List.of(evento));
        doAnswer(chamada -> {
            CorrelationData confirmacao = chamada.getArgument(3);
            confirmacao.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        doThrow(new RuntimeException("Falha ao atualizar outbox")).when(outboxRepository).save(evento);

        scheduler.processarOutbox();

        verify(outboxRepository).findByProcessadoFalseOrderByDataCriacaoAsc();
        verify(outboxRepository).save(evento);
    }

    @Test
    void falhaAoPublicarMantemEventoPendente() {
        var evento = new OutboxEvent("RESERVA", "123", "assento.reservar", "{\"idCompra\":\"123\"}");
        evento.setId(UUID.randomUUID());
        when(outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc()).thenReturn(List.of(evento));
        doThrow(new AmqpException("RabbitMQ indisponível"))
                .when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        scheduler.processarOutbox();

        assertThat(evento.isProcessado()).isFalse();
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void confirmacaoNegativaMantemEventoPendente() {
        var evento = new OutboxEvent("RESERVA", "123", "assento.reservar", "{}");
        evento.setId(UUID.randomUUID());
        when(outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc()).thenReturn(List.of(evento));
        doAnswer(chamada -> {
            CorrelationData confirmacao = chamada.getArgument(3);
            confirmacao.getFuture().complete(new CorrelationData.Confirm(false, "exchange indisponível"));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        scheduler.processarOutbox();

        assertThat(evento.isProcessado()).isFalse();
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void mensagemSemRotaMantemEventoPendente() {
        var evento = new OutboxEvent("RESERVA", "123", "assento.reservar", "{}");
        evento.setId(UUID.randomUUID());
        when(outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc()).thenReturn(List.of(evento));
        doAnswer(chamada -> {
            Message mensagem = chamada.getArgument(2);
            CorrelationData confirmacao = chamada.getArgument(3);
            confirmacao.setReturned(new ReturnedMessage(mensagem, 312, "NO_ROUTE",
                    "ticketflow.assento", "assento.reservar"));
            confirmacao.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        scheduler.processarOutbox();

        assertThat(evento.isProcessado()).isFalse();
        verify(outboxRepository, never()).save(any());
    }
}
