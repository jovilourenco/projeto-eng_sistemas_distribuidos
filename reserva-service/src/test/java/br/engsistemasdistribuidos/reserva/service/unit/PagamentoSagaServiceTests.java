package br.engsistemasdistribuidos.reserva.service.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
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

import com.fasterxml.jackson.databind.ObjectMapper;

import br.engsistemasdistribuidos.reserva.model.EstadoReserva;
import br.engsistemasdistribuidos.reserva.model.Ingresso;
import br.engsistemasdistribuidos.reserva.model.MetodoPagamento;
import br.engsistemasdistribuidos.reserva.model.MotivoCancelamento;
import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.model.Reserva;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;
import br.engsistemasdistribuidos.reserva.repository.ReservaRepository;
import br.engsistemasdistribuidos.reserva.repository.ChavePagamentoRepository;
import br.engsistemasdistribuidos.reserva.service.PagamentoGateway;
import br.engsistemasdistribuidos.reserva.service.impl.PagamentoSagaService;

@ExtendWith(MockitoExtension.class)
@SuppressWarnings("unchecked")
class PagamentoSagaServiceTests {

    private final UUID idCompra = UUID.randomUUID();

    @Mock
    private ReservaRepository reservaRepository;

    @Mock
    private OutboxEventRepository outboxRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Mock
    private PagamentoGateway pagamentoGateway;

    @Mock
    private ChavePagamentoRepository chavePagamentoRepository;

    private PagamentoSagaService service;

    @BeforeEach
    void setUp() {
        service = new PagamentoSagaService(reservaRepository, outboxRepository, transactionTemplate,
                new ObjectMapper().findAndRegisterModules(), pagamentoGateway, chavePagamentoRepository);
        when(transactionTemplate.execute(any())).thenAnswer(invocacao ->
                ((TransactionCallback<Object>) invocacao.getArgument(0)).doInTransaction(null));
    }

    @Test
    void pedidoEmIniciada_soCobraAposReservaDeAssentos() {
        Reserva reserva = reserva(EstadoReserva.INICIADA);
        when(reservaRepository.findComIngressosById(idCompra)).thenReturn(Optional.of(reserva));

        service.executar(idCompra);

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.INICIADA);
        verify(pagamentoGateway, never()).cobrar(any(), any());
    }

    @Test
    void aprovado_criaUmaTentativaEEnviaVenda() {
        Reserva reserva = reserva(EstadoReserva.AGUARDANDO_PAGAMENTO);
        when(reservaRepository.findComIngressosById(idCompra)).thenReturn(Optional.of(reserva));
        when(pagamentoGateway.cobrar(any(), any())).thenReturn(PagamentoGateway.Resultado.APROVADO);

        service.executar(idCompra);
        service.executar(idCompra);

        assertThat(reserva.getNumeroTentativa()).isEqualTo(1);
        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.CONFIRMANDO);
        ArgumentCaptor<OutboxEvent> evento = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository).save(evento.capture());
        assertThat(evento.getValue().getTipoEvento()).isEqualTo("assento.vender");
    }

    @Test
    void recusado_iniciaCompensacaoSemNovaCobranca() {
        Reserva reserva = reserva(EstadoReserva.AGUARDANDO_PAGAMENTO);
        when(reservaRepository.findComIngressosById(idCompra)).thenReturn(Optional.of(reserva));
        when(pagamentoGateway.cobrar(any(), any())).thenReturn(PagamentoGateway.Resultado.RECUSADO);

        service.executar(idCompra);

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.COMPENSANDO);
        assertThat(reserva.getMotivoCancelamento()).isEqualTo(MotivoCancelamento.PAGAMENTO_RECUSADO);
        ArgumentCaptor<OutboxEvent> evento = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository).save(evento.capture());
        assertThat(evento.getValue().getTipoEvento()).isEqualTo("assento.liberar");
    }

    @Test
    void resultadoDesconhecido_permaneceAteResolverSemRepetirCobranca() {
        Reserva reserva = reserva(EstadoReserva.AGUARDANDO_PAGAMENTO);
        when(reservaRepository.findComIngressosById(idCompra)).thenReturn(Optional.of(reserva));
        when(pagamentoGateway.cobrar(any(), any())).thenReturn(PagamentoGateway.Resultado.DESCONHECIDO);
        when(pagamentoGateway.resolver(any())).thenReturn(PagamentoGateway.Resultado.APROVADO);

        service.executar(idCompra);
        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.PROCESSANDO_PAGAMENTO);
        service.resolver(idCompra, 1, LocalDateTime.now());

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.CONFIRMANDO);
        verify(pagamentoGateway, times(1)).cobrar(any(), any());
    }

    @Test
    void resultadoDeTentativaAntiga_naoAlteraTentativaAtual() {
        Reserva reserva = reserva(EstadoReserva.AGUARDANDO_PAGAMENTO);
        reserva.iniciarTentativa(LocalDateTime.now());
        reserva.setEstado(EstadoReserva.AGUARDANDO_PAGAMENTO);
        reserva.iniciarTentativa(LocalDateTime.now());
        when(reservaRepository.findComIngressosById(idCompra)).thenReturn(Optional.of(reserva));

        service.aplicarResultado(idCompra, 1, PagamentoGateway.Resultado.APROVADO, LocalDateTime.now());

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.PROCESSANDO_PAGAMENTO);
        assertThat(reserva.getNumeroTentativa()).isEqualTo(2);
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void anuladaAposPrazo_compensaSemRepetirCobranca() {
        Reserva reserva = reserva(EstadoReserva.AGUARDANDO_PAGAMENTO);
        reserva.iniciarTentativa(LocalDateTime.now().minusMinutes(10));
        reserva.setDataExpiracao(LocalDateTime.now().minusSeconds(1));
        when(reservaRepository.findComIngressosById(idCompra)).thenReturn(Optional.of(reserva));

        service.aplicarResultado(idCompra, 1, PagamentoGateway.Resultado.ANULADA, LocalDateTime.now());

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.COMPENSANDO);
        assertThat(reserva.getMotivoCancelamento()).isEqualTo(MotivoCancelamento.PRAZO_VENCIDO);
    }

    @Test
    void anuladaDentroDoPrazoLiberaPedidoParaNovaTentativa() {
        Reserva reserva = reserva(EstadoReserva.AGUARDANDO_PAGAMENTO);
        reserva.iniciarTentativa(LocalDateTime.now().minusMinutes(1));
        when(reservaRepository.findComIngressosById(idCompra)).thenReturn(Optional.of(reserva));

        service.aplicarResultado(idCompra, 1, PagamentoGateway.Resultado.ANULADA, LocalDateTime.now());

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.AGUARDANDO_PAGAMENTO);
        assertThat(reserva.isPagamentoSolicitado()).isFalse();
        verify(chavePagamentoRepository).deleteByIdReservaAndChave(idCompra, "chave");
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void semCobrancaLiberaNovoPedidoSemRepetirTentativaAnterior() {
        Reserva reserva = reserva(EstadoReserva.AGUARDANDO_PAGAMENTO);
        when(reservaRepository.findComIngressosById(idCompra)).thenReturn(Optional.of(reserva));
        when(pagamentoGateway.cobrar(any(), any())).thenReturn(PagamentoGateway.Resultado.SEM_COBRANCA);

        service.executar(idCompra);
        service.executar(idCompra);

        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.AGUARDANDO_PAGAMENTO);
        assertThat(reserva.isPagamentoSolicitado()).isFalse();
        assertThat(reserva.getNumeroTentativa()).isEqualTo(1);
        verify(pagamentoGateway, times(1)).cobrar(any(), any());
    }

    private Reserva reserva(EstadoReserva estado) {
        Reserva reserva = new Reserva();
        reserva.setId(idCompra);
        reserva.setIdEvento(1);
        reserva.setIdUsuario(2);
        reserva.setEstado(estado);
        reserva.setDataExpiracao(LocalDateTime.now().plusMinutes(5));
        reserva.registrarPedidoPagamento("chave", "hash", MetodoPagamento.PIX, null, LocalDateTime.now());
        Ingresso ingresso = new Ingresso();
        ingresso.setIdAssento(10);
        reserva.adicionarIngresso(ingresso);
        return reserva;
    }
}
