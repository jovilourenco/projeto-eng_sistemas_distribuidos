package br.engsistemasdistribuidos.reserva.service.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.data.domain.PageRequest;

import br.engsistemasdistribuidos.reserva.mensageria.OutboxPublicador;
import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;
import br.engsistemasdistribuidos.reserva.scheduler.OutboxRelayScheduler;

@ExtendWith(MockitoExtension.class)
public class OutboxRelaySchedulerTests {

    private static final int LOTE = 100;

    @Mock
    private OutboxEventRepository outboxRepository;

    @Mock
    private OutboxPublicador publicador;

    private OutboxRelayScheduler scheduler;

    @BeforeEach
    void criarScheduler() {
        scheduler = new OutboxRelayScheduler(outboxRepository, publicador, LOTE);
    }

    @Test
    void testProcessarOutboxComSucesso() {
        var id = UUID.randomUUID();
        var agora = LocalDateTime.now();

        var evento = new OutboxEvent();
        evento.setId(id);
        evento.setAgregadoTipo("RESERVA");
        evento.setAgregadoId("999");
        evento.setTipoEvento("assento.reservar");
        evento.setPayload("{\"idAssentos\": [7]}");
        evento.setProcessado(false);
        evento.setDataCriacao(agora);

        pendentes(evento);
        when(publicador.publicar(evento)).thenReturn(true);
        when(outboxRepository.save(evento)).thenReturn(evento);

        scheduler.processarOutbox();

        assertThat(evento.getId()).isEqualTo(id);
        assertThat(evento.getTipoEvento()).isEqualTo("assento.reservar");
        assertThat(evento.getPayload()).isEqualTo("{\"idAssentos\": [7]}");
        assertThat(evento.getDataCriacao()).isEqualTo(agora);
        assertThat(evento.isProcessado()).isTrue();

        InOrder ordem = inOrder(publicador, outboxRepository);
        ordem.verify(publicador).publicar(evento);
        ordem.verify(outboxRepository).save(evento);
    }

    @Test
    void testBuscaPendentesEmLote() {
        when(outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc(any())).thenReturn(Collections.emptyList());

        scheduler.processarOutbox();

        verify(outboxRepository).findByProcessadoFalseOrderByDataCriacaoAsc(PageRequest.of(0, LOTE));
    }

    @Test
    void testNaoProcessarOutboxQuandoListaEstiverVazia() {
        when(outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc(any())).thenReturn(Collections.emptyList());

        scheduler.processarOutbox();

        verify(publicador, never()).publicar(any());
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void testPublicaNaOrdemEMarcaTodosQuandoConfirmados() {
        var reservar = evento("assento.reservar");
        var liberar = evento("assento.liberar");
        pendentes(reservar, liberar);
        when(publicador.publicar(any())).thenReturn(true);

        scheduler.processarOutbox();

        InOrder ordem = inOrder(publicador, outboxRepository);
        ordem.verify(publicador).publicar(reservar);
        ordem.verify(outboxRepository).save(reservar);
        ordem.verify(publicador).publicar(liberar);
        ordem.verify(outboxRepository).save(liberar);
        assertThat(reservar.isProcessado()).isTrue();
        assertThat(liberar.isProcessado()).isTrue();
    }

    @Test
    void testSemConfirmacao_eventoFicaPendenteECicloPara() {
        var primeiro = evento("assento.reservar");
        var segundo = evento("assento.liberar");
        pendentes(primeiro, segundo);
        when(publicador.publicar(primeiro)).thenReturn(false);

        scheduler.processarOutbox();

        assertThat(primeiro.isProcessado()).isFalse();
        assertThat(segundo.isProcessado()).isFalse();
        verify(publicador, never()).publicar(segundo);
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void testBrokerForaDoAr_eventoFicaPendenteSemPropagarErro() {
        var primeiro = evento("assento.reservar");
        var segundo = evento("assento.liberar");
        pendentes(primeiro, segundo);
        when(publicador.publicar(primeiro)).thenThrow(new AmqpConnectException(new java.net.ConnectException()));

        scheduler.processarOutbox();

        assertThat(primeiro.isProcessado()).isFalse();
        verify(publicador, never()).publicar(segundo);
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void testFalhaAoMarcarComoProcessado_naoPropagaEParaOCiclo() {
        var primeiro = evento("assento.reservar");
        var segundo = evento("assento.liberar");
        pendentes(primeiro, segundo);
        when(publicador.publicar(primeiro)).thenReturn(true);
        doThrow(new RuntimeException("Falha ao atualizar outbox")).when(outboxRepository).save(primeiro);

        scheduler.processarOutbox();

        verify(outboxRepository).save(primeiro);
        verify(publicador, never()).publicar(segundo);
    }

    private void pendentes(OutboxEvent... eventos) {
        when(outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc(any())).thenReturn(List.of(eventos));
    }

    private static OutboxEvent evento(String tipo) {
        var evento = new OutboxEvent("RESERVA", UUID.randomUUID().toString(), tipo, "{\"idAssentos\": [7]}");
        evento.setId(UUID.randomUUID());
        return evento;
    }
}
