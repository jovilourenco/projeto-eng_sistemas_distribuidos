package br.engsistemasdistribuidos.reserva.service.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.beans.factory.ObjectProvider;

import com.fasterxml.jackson.databind.ObjectMapper;

import br.engsistemasdistribuidos.reserva.model.EstadoReserva;
import br.engsistemasdistribuidos.reserva.model.Ingresso;
import br.engsistemasdistribuidos.reserva.model.MotivoCancelamento;
import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.model.Reserva;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;
import br.engsistemasdistribuidos.reserva.repository.ReservaRepository;
import br.engsistemasdistribuidos.reserva.scheduler.SagaScheduler;
import br.engsistemasdistribuidos.reserva.service.impl.PagamentoSagaService;

@ExtendWith(MockitoExtension.class)
@SuppressWarnings("unchecked")
class SagaSchedulerTests {

    private static final LocalDateTime AGORA = LocalDateTime.of(2026, 11, 30, 12, 0);

    @Mock
    private ReservaRepository reservaRepository;

    @Mock
    private OutboxEventRepository outboxRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Mock
    private ObjectProvider<PagamentoSagaService> pagamentoSagaProvider;

    @Mock
    private PagamentoSagaService pagamentoSagaService;

    private SagaScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new SagaScheduler(reservaRepository, outboxRepository, transactionTemplate,
                new ObjectMapper().findAndRegisterModules(), pagamentoSagaProvider);
        org.mockito.Mockito.lenient().when(transactionTemplate.execute(any())).thenAnswer(invocacao ->
                ((TransactionCallback<Object>) invocacao.getArgument(0)).doInTransaction(null));
    }

    @Test
    void prazoVencido_iniciadaEntraEmCompensacaoUmaVez() {
        Reserva reserva = reserva(EstadoReserva.INICIADA);
        when(reservaRepository.findByEstadoInAndDataExpiracaoLessThanEqual(any(), any()))
                .thenReturn(List.of(reserva));
        when(reservaRepository.findComIngressosById(reserva.getId())).thenReturn(Optional.of(reserva));

        scheduler.processarPrazos(AGORA);
        scheduler.processarPrazos(AGORA);

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.COMPENSANDO);
        assertThat(reserva.getMotivoCancelamento()).isEqualTo(MotivoCancelamento.PRAZO_VENCIDO);
        ArgumentCaptor<OutboxEvent> evento = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository, times(1)).save(evento.capture());
        assertThat(evento.getValue().getTipoEvento()).isEqualTo("assento.liberar");
    }

    @Test
    void prazoVencido_aguardandoPagamentoEntraEmCompensacao() {
        Reserva reserva = reserva(EstadoReserva.AGUARDANDO_PAGAMENTO);
        when(reservaRepository.findByEstadoInAndDataExpiracaoLessThanEqual(any(), any()))
                .thenReturn(List.of(reserva));
        when(reservaRepository.findComIngressosById(reserva.getId())).thenReturn(Optional.of(reserva));

        scheduler.processarPrazos(AGORA);

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.COMPENSANDO);
        assertThat(reserva.getMotivoCancelamento()).isEqualTo(MotivoCancelamento.PRAZO_VENCIDO);
    }

    @Test
    void comandoPublicadoSemResposta_eReenviadoAposIntervalo() {
        Reserva reserva = reserva(EstadoReserva.CONFIRMANDO);
        OutboxEvent anterior = new OutboxEvent("RESERVA", reserva.getId().toString(),
                "assento.vender", "{}");
        anterior.setProcessado(true);
        anterior.setDataCriacao(AGORA.minusMinutes(2));
        when(reservaRepository.findByEstadoIn(any())).thenReturn(List.of(reserva));
        when(reservaRepository.findComIngressosById(reserva.getId())).thenReturn(Optional.of(reserva));
        when(outboxRepository.findFirstByAgregadoIdAndTipoEventoOrderByDataCriacaoDesc(
                reserva.getId().toString(), "assento.vender")).thenReturn(Optional.of(anterior));

        scheduler.reenviarComandos(AGORA);

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.CONFIRMANDO);
        assertThat(reserva.getDataUltimoReenvio()).isEqualTo(AGORA);
        ArgumentCaptor<OutboxEvent> evento = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository).save(evento.capture());
        assertThat(evento.getValue().getTipoEvento()).isEqualTo("assento.vender");
    }

    @Test
    void comandoAindaNaoPublicado_naoEReenviado() {
        Reserva reserva = reserva(EstadoReserva.INICIADA);
        OutboxEvent anterior = new OutboxEvent("RESERVA", reserva.getId().toString(),
                "assento.reservar", "{}");
        anterior.setDataCriacao(AGORA.minusMinutes(2));
        when(reservaRepository.findByEstadoIn(any())).thenReturn(List.of(reserva));
        when(reservaRepository.findComIngressosById(reserva.getId())).thenReturn(Optional.of(reserva));
        when(outboxRepository.findFirstByAgregadoIdAndTipoEventoOrderByDataCriacaoDesc(
                reserva.getId().toString(), "assento.reservar")).thenReturn(Optional.of(anterior));

        scheduler.reenviarComandos(AGORA);

        verify(outboxRepository, never()).save(any());
    }

    @Test
    void tentativaIncertaAntiga_eResolvidaSemNovaCobranca() {
        Reserva reserva = reserva(EstadoReserva.AGUARDANDO_PAGAMENTO);
        reserva.iniciarTentativa(AGORA.minusMinutes(2));
        when(pagamentoSagaProvider.getIfAvailable()).thenReturn(pagamentoSagaService);
        when(reservaRepository.findByEstadoAndDataTentativaLessThanEqual(
                EstadoReserva.PROCESSANDO_PAGAMENTO, AGORA.minusSeconds(31)))
                .thenReturn(List.of(reserva));

        scheduler.resolverPagamentos(AGORA);

        verify(pagamentoSagaService).resolver(reserva.getId(), 1, AGORA);
    }

    private static Reserva reserva(EstadoReserva estado) {
        Reserva reserva = new Reserva();
        reserva.setId(UUID.randomUUID());
        reserva.setIdEvento(1);
        reserva.setEstado(estado);
        reserva.setDataExpiracao(AGORA.minusSeconds(1));
        Ingresso ingresso = new Ingresso();
        ingresso.setIdAssento(10);
        reserva.adicionarIngresso(ingresso);
        return reserva;
    }
}
