package br.engsistemasdistribuidos.reserva.service.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;

import br.engsistemasdistribuidos.reserva.mensageria.RespostaAssento;
import br.engsistemasdistribuidos.reserva.mensageria.ValorAssento;
import br.engsistemasdistribuidos.reserva.model.EstadoReserva;
import br.engsistemasdistribuidos.reserva.model.Ingresso;
import br.engsistemasdistribuidos.reserva.model.MotivoCancelamento;
import br.engsistemasdistribuidos.reserva.model.MetodoPagamento;
import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.model.Reserva;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;
import br.engsistemasdistribuidos.reserva.repository.ReservaRepository;
import br.engsistemasdistribuidos.reserva.service.impl.RespostaAssentoServiceImpl;
import br.engsistemasdistribuidos.reserva.service.impl.PagamentoSagaService;

@ExtendWith(MockitoExtension.class)
@SuppressWarnings("unchecked")
class RespostaAssentoServiceImplTests {

    private static final UUID ID_COMPRA = UUID.randomUUID();
    private static final List<Integer> ASSENTOS = List.of(10, 11);

    @Mock
    private ReservaRepository reservaRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private OutboxEventRepository outboxRepository;

    @Mock
    private ObjectProvider<PagamentoSagaService> pagamentoSagaProvider;

    @Mock
    private PagamentoSagaService pagamentoSagaService;

    private RespostaAssentoServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new RespostaAssentoServiceImpl(reservaRepository, transactionTemplate, redisTemplate,
                outboxRepository, new ObjectMapper().findAndRegisterModules(), pagamentoSagaProvider);
        when(transactionTemplate.execute(any())).thenAnswer(invocacao ->
                ((TransactionCallback<Object>) invocacao.getArgument(0)).doInTransaction(null));
    }

    @Test
    void assentoReservado_gravaPrimeirosValoresEAvancaCompra() {
        Reserva reserva = reservaIniciada();
        when(reservaRepository.findComIngressosById(ID_COMPRA)).thenReturn(Optional.of(reserva));

        service.processar(resposta("assento.reservado", List.of(
                new ValorAssento(10, new BigDecimal("250.00")),
                new ValorAssento(11, new BigDecimal("180.00")))));

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.AGUARDANDO_PAGAMENTO);
        assertThat(reserva.getValorTotal()).isEqualByComparingTo("430.00");
        assertThat(reserva.getIngressos()).extracting(Ingresso::getValor)
                .containsExactly(new BigDecimal("250.00"), new BigDecimal("180.00"));
    }

    @Test
    void assentoReservado_comPedidoPendenteIniciaPagamento() {
        Reserva reserva = reservaIniciada();
        reserva.registrarPedidoPagamento("chave", "hash", MetodoPagamento.PIX, null,
                java.time.LocalDateTime.now());
        when(reservaRepository.findComIngressosById(ID_COMPRA)).thenReturn(Optional.of(reserva));
        when(pagamentoSagaProvider.getIfAvailable()).thenReturn(pagamentoSagaService);

        service.processar(resposta("assento.reservado", List.of(
                new ValorAssento(10, new BigDecimal("250.00")),
                new ValorAssento(11, new BigDecimal("180.00")))));

        verify(pagamentoSagaService).executar(ID_COMPRA);
    }

    @Test
    void assentoIndisponivel_redisIndisponivelMantemCancelamento() {
        Reserva reserva = reservaIniciada();
        when(reservaRepository.findComIngressosById(ID_COMPRA)).thenReturn(Optional.of(reserva));
        doThrow(new DataAccessResourceFailureException("Redis indisponível"))
                .when(redisTemplate).execute(any(RedisScript.class), any(), any());

        service.processar(resposta("assento.indisponivel", null));

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.CANCELADA);
        assertThat(reserva.getMotivoCancelamento()).isEqualTo(MotivoCancelamento.ASSENTO_INDISPONIVEL);
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of("assento:trava:10", "assento:trava:11")),
                eq(ID_COMPRA.toString()));
    }

    @Test
    void assentoLiberado_concluiCompensacaoEPreservaMotivo() {
        Reserva reserva = reservaIniciada();
        reserva.setEstado(EstadoReserva.COMPENSANDO);
        reserva.setMotivoCancelamento(MotivoCancelamento.PRAZO_VENCIDO);
        when(reservaRepository.findComIngressosById(ID_COMPRA)).thenReturn(Optional.of(reserva));

        service.processar(resposta("assento.liberado", null));

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.CANCELADA);
        assertThat(reserva.getMotivoCancelamento()).isEqualTo(MotivoCancelamento.PRAZO_VENCIDO);
        verify(redisTemplate).execute(any(RedisScript.class),
                eq(List.of("assento:trava:10", "assento:trava:11")), eq(ID_COMPRA.toString()));
    }

    @Test
    void assentoVendido_concluiCompraERegistraNotificacao() {
        Reserva reserva = reservaIniciada();
        reserva.setEstado(EstadoReserva.CONFIRMANDO);
        when(reservaRepository.findComIngressosById(ID_COMPRA)).thenReturn(Optional.of(reserva));
        when(redisTemplate.execute(any(RedisScript.class), any(), any())).thenReturn(1L);

        service.processar(resposta("assento.vendido", null));

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.CONCLUIDA);
        ArgumentCaptor<OutboxEvent> evento = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository).save(evento.capture());
        assertThat(evento.getValue().getTipoEvento()).isEqualTo("compra.concluida");
        assertThat(evento.getValue().getAgregadoId()).isEqualTo(ID_COMPRA.toString());
        verify(redisTemplate).execute(any(RedisScript.class),
                eq(List.of("assento:trava:10", "assento:trava:11")), eq(ID_COMPRA.toString()));
    }

    @Test
    void assentoVendido_repetidoNaoDuplicaNotificacao() {
        Reserva reserva = reservaIniciada();
        reserva.setEstado(EstadoReserva.CONCLUIDA);
        when(reservaRepository.findComIngressosById(ID_COMPRA)).thenReturn(Optional.of(reserva));
        when(redisTemplate.execute(any(RedisScript.class), any(), any())).thenReturn(1L);

        service.processar(resposta("assento.vendido", null));

        verify(outboxRepository, never()).save(any());
    }

    @Test
    void assentoVendido_redisIndisponivelPropagaFalhaParaReentrega() {
        Reserva reserva = reservaIniciada();
        reserva.setEstado(EstadoReserva.CONFIRMANDO);
        when(reservaRepository.findComIngressosById(ID_COMPRA)).thenReturn(Optional.of(reserva));
        doThrow(new DataAccessResourceFailureException("Redis indisponível"))
                .when(redisTemplate).execute(any(RedisScript.class), any(), any());

        assertThatThrownBy(() -> service.processar(resposta("assento.vendido", null)))
                .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.CONCLUIDA);
    }

    @Test
    void vendaRecusada_sinalizaIntervencaoSemCancelarPagamentoAprovado() {
        Reserva reserva = reservaIniciada();
        reserva.setEstado(EstadoReserva.CONFIRMANDO);
        when(reservaRepository.findComIngressosById(ID_COMPRA)).thenReturn(Optional.of(reserva));

        service.processar(resposta("assento.venda_recusada", null));

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.CONFIRMANDO);
        assertThat(reserva.isIntervencaoManual()).isTrue();
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void liberacaoRecusada_sinalizaIntervencaoSemConcluirCompensacao() {
        Reserva reserva = reservaIniciada();
        reserva.setEstado(EstadoReserva.COMPENSANDO);
        reserva.setMotivoCancelamento(MotivoCancelamento.PRAZO_VENCIDO);
        when(reservaRepository.findComIngressosById(ID_COMPRA)).thenReturn(Optional.of(reserva));

        service.processar(resposta("assento.liberacao_recusada", null));

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.COMPENSANDO);
        assertThat(reserva.isIntervencaoManual()).isTrue();
    }

    @Test
    void recusasForaDoEstadoEsperadoNaoAlteramReserva() {
        Reserva reserva = reservaIniciada();
        when(reservaRepository.findComIngressosById(ID_COMPRA)).thenReturn(Optional.of(reserva));

        service.processar(resposta("assento.venda_recusada", null));
        service.processar(resposta("assento.liberacao_recusada", null));

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.INICIADA);
        assertThat(reserva.isIntervencaoManual()).isFalse();
        assertThat(reserva.getValorTotal()).isNull();
    }

    @Test
    void respostaReservada_conflitoDeVersaoReavaliaEstado() {
        Reserva antiga = reservaIniciada();
        Reserva atual = reservaIniciada();
        atual.setEstado(EstadoReserva.CANCELADA);
        atual.setMotivoCancelamento(MotivoCancelamento.ASSENTO_INDISPONIVEL);
        when(reservaRepository.findComIngressosById(ID_COMPRA))
                .thenReturn(Optional.of(antiga), Optional.of(atual));
        when(reservaRepository.saveAndFlush(antiga))
                .thenThrow(new ObjectOptimisticLockingFailureException(Reserva.class, ID_COMPRA));

        service.processar(resposta("assento.reservado", List.of(
                new ValorAssento(10, new BigDecimal("250.00")),
                new ValorAssento(11, new BigDecimal("180.00")))));

        verify(reservaRepository, times(2)).findComIngressosById(ID_COMPRA);
        assertThat(atual.getEstado()).isEqualTo(EstadoReserva.CANCELADA);
        assertThat(atual.getValorTotal()).isNull();
    }

    @Test
    void respostaReservada_tresConflitosPropagamExcecao() {
        when(reservaRepository.findComIngressosById(ID_COMPRA))
                .thenAnswer(invocacao -> Optional.of(reservaIniciada()));
        when(reservaRepository.saveAndFlush(any(Reserva.class)))
                .thenThrow(new ObjectOptimisticLockingFailureException(Reserva.class, ID_COMPRA));

        assertThatThrownBy(() -> service.processar(resposta("assento.reservado", List.of(
                new ValorAssento(10, new BigDecimal("250.00")),
                new ValorAssento(11, new BigDecimal("180.00"))))))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        verify(reservaRepository, times(3)).findComIngressosById(ID_COMPRA);
    }

    private static Reserva reservaIniciada() {
        Reserva reserva = new Reserva();
        reserva.setId(ID_COMPRA);
        reserva.setIdEvento(1);
        reserva.setIdUsuario(2);
        reserva.setEstado(EstadoReserva.INICIADA);
        for (Integer idAssento : ASSENTOS) {
            Ingresso ingresso = new Ingresso();
            ingresso.setIdAssento(idAssento);
            reserva.adicionarIngresso(ingresso);
        }
        return reserva;
    }

    private static RespostaAssento resposta(String tipo, List<ValorAssento> valores) {
        return new RespostaAssento(UUID.randomUUID(), UUID.randomUUID(), ID_COMPRA, ASSENTOS,
                tipo, valores, Instant.now());
    }
}
