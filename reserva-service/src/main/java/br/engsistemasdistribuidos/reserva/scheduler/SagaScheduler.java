package br.engsistemasdistribuidos.reserva.scheduler;

import java.time.LocalDateTime;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import br.engsistemasdistribuidos.reserva.mensageria.ComandoAssento;
import br.engsistemasdistribuidos.reserva.model.EstadoReserva;
import br.engsistemasdistribuidos.reserva.model.MotivoCancelamento;
import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.model.Reserva;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;
import br.engsistemasdistribuidos.reserva.repository.ReservaRepository;
import br.engsistemasdistribuidos.reserva.service.impl.PagamentoSagaService;

@Component
public class SagaScheduler {

    private static final Logger log = LoggerFactory.getLogger(SagaScheduler.class);
    private static final List<EstadoReserva> ESTADOS_EXPIRAVEIS =
            List.of(EstadoReserva.INICIADA, EstadoReserva.AGUARDANDO_PAGAMENTO);
    private static final List<EstadoReserva> ESTADOS_PENDENTES =
            List.of(EstadoReserva.INICIADA, EstadoReserva.CONFIRMANDO, EstadoReserva.COMPENSANDO);
    private static final Duration INTERVALO_REENVIO = Duration.ofMinutes(1);

    private final ReservaRepository reservaRepository;
    private final OutboxEventRepository outboxRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<PagamentoSagaService> pagamentoSagaProvider;

    public SagaScheduler(ReservaRepository reservaRepository, OutboxEventRepository outboxRepository,
                         TransactionTemplate transactionTemplate, ObjectMapper objectMapper,
                         ObjectProvider<PagamentoSagaService> pagamentoSagaProvider) {
        this.reservaRepository = reservaRepository;
        this.outboxRepository = outboxRepository;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
        this.pagamentoSagaProvider = pagamentoSagaProvider;
    }

    @Scheduled(fixedDelay = 30_000)
    public void executar() {
        LocalDateTime agora = LocalDateTime.now();
        processarPrazos(agora);
        reenviarComandos(agora);
        resolverPagamentos(agora);
    }

    public void processarPrazos(LocalDateTime agora) {
        var vencidas = reservaRepository.findByEstadoInAndDataExpiracaoLessThanEqual(ESTADOS_EXPIRAVEIS, agora);
        for (Reserva reserva : vencidas) {
            try {
                expirar(reserva.getId(), agora);
            } catch (ObjectOptimisticLockingFailureException e) {
                // Outra transição venceu; a próxima execução reavalia o estado confirmado.
                log.debug("Compra {} alterada durante a verificação do prazo", reserva.getId());
            }
        }
    }

    private void expirar(UUID idCompra, LocalDateTime agora) {
        transactionTemplate.execute(status -> {
            var encontrada = reservaRepository.findComIngressosById(idCompra);
            if (encontrada.isEmpty()) {
                return null;
            }
            Reserva reserva = encontrada.get();
            if (!ESTADOS_EXPIRAVEIS.contains(reserva.getEstado())
                    || reserva.getDataExpiracao().isAfter(agora)) {
                return null;
            }
            reserva.setEstado(EstadoReserva.COMPENSANDO);
            reserva.setMotivoCancelamento(MotivoCancelamento.PRAZO_VENCIDO);
            reservaRepository.saveAndFlush(reserva);
            gravarComando(reserva, ComandoAssento.LIBERAR);
            return null;
        });
    }

    public void reenviarComandos(LocalDateTime agora) {
        for (Reserva reserva : reservaRepository.findByEstadoIn(ESTADOS_PENDENTES)) {
            try {
                reenviar(reserva.getId(), agora);
            } catch (ObjectOptimisticLockingFailureException e) {
                log.debug("Compra {} alterada durante o reenvio do comando", reserva.getId());
            }
        }
    }

    private void reenviar(UUID idCompra, LocalDateTime agora) {
        transactionTemplate.execute(status -> {
            var encontrada = reservaRepository.findComIngressosById(idCompra);
            if (encontrada.isEmpty() || encontrada.get().isIntervencaoManual()) {
                return null;
            }
            Reserva reserva = encontrada.get();
            String tipo = switch (reserva.getEstado()) {
                case INICIADA -> ComandoAssento.RESERVAR;
                case CONFIRMANDO -> ComandoAssento.VENDER;
                case COMPENSANDO -> ComandoAssento.LIBERAR;
                default -> null;
            };
            if (tipo == null) {
                return null;
            }
            var anterior = outboxRepository.findFirstByAgregadoIdAndTipoEventoOrderByDataCriacaoDesc(
                    idCompra.toString(), tipo);
            if (anterior.isPresent() && (!anterior.get().isProcessado()
                    || anterior.get().getDataCriacao().isAfter(agora.minus(INTERVALO_REENVIO)))) {
                return null;
            }
            // A versão impede gravar um comando para um estado que mudou durante esta transação.
            reserva.setDataUltimoReenvio(agora);
            reservaRepository.saveAndFlush(reserva);
            gravarComando(reserva, tipo);
            return null;
        });
    }

    private void gravarComando(Reserva reserva, String tipo) {
        List<Integer> assentos = reserva.getIngressos().stream().map(ingresso -> ingresso.getIdAssento()).toList();
        ComandoAssento comando = ComandoAssento.novo(reserva.getId(), reserva.getIdEvento(), assentos);
        try {
            outboxRepository.save(new OutboxEvent("RESERVA", reserva.getId().toString(), tipo,
                    objectMapper.writeValueAsString(comando)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Falha ao serializar o comando " + tipo, e);
        }
    }

    public void resolverPagamentos(LocalDateTime agora) {
        PagamentoSagaService pagamentoSaga = pagamentoSagaProvider.getIfAvailable();
        if (pagamentoSaga == null) {
            return;
        }
        // A margem de 30 segundos evita disputar com a chamada de cobrança ainda em andamento.
        var pendentes = reservaRepository.findByEstadoAndDataTentativaLessThanEqual(
                EstadoReserva.PROCESSANDO_PAGAMENTO, agora.minusSeconds(31));
        for (Reserva reserva : pendentes) {
            pagamentoSaga.resolver(reserva.getId(), reserva.getNumeroTentativa(), agora);
        }
    }
}
