package br.engsistemasdistribuidos.reserva.service.impl;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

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
import br.engsistemasdistribuidos.reserva.repository.ChavePagamentoRepository;
import br.engsistemasdistribuidos.reserva.service.PagamentoGateway;

/** Regras de pagamento da SAGA, independentes do transporte HTTP. */
public class PagamentoSagaService {

    private final ReservaRepository reservaRepository;
    private final OutboxEventRepository outboxRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final PagamentoGateway pagamentoGateway;
    private final ChavePagamentoRepository chavePagamentoRepository;

    public PagamentoSagaService(ReservaRepository reservaRepository, OutboxEventRepository outboxRepository,
                                TransactionTemplate transactionTemplate, ObjectMapper objectMapper,
                                PagamentoGateway pagamentoGateway, ChavePagamentoRepository chavePagamentoRepository) {
        this.reservaRepository = reservaRepository;
        this.outboxRepository = outboxRepository;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
        this.pagamentoGateway = pagamentoGateway;
        this.chavePagamentoRepository = chavePagamentoRepository;
    }

    public void executar(UUID idCompra) {
        PagamentoGateway.Cobranca cobranca = transactionTemplate.execute(status -> {
            var encontrada = reservaRepository.findComIngressosById(idCompra);
            if (encontrada.isEmpty()) {
                return null;
            }
            Reserva reserva = encontrada.get();
            if (reserva.getEstado() != EstadoReserva.AGUARDANDO_PAGAMENTO || !reserva.isPagamentoSolicitado()
                    || !LocalDateTime.now().isBefore(reserva.getDataExpiracao())) {
                return null;
            }
            reserva.iniciarTentativa(LocalDateTime.now());
            reservaRepository.saveAndFlush(reserva);
            return new PagamentoGateway.Cobranca(idCompra, reserva.getNumeroTentativa(), reserva.getValorTotal(),
                    reserva.getMetodoPagamento(), reserva.getSimulacaoPagamento());
        });
        if (cobranca == null) {
            return;
        }
        PagamentoGateway.Resultado resultado;
        try {
            resultado = pagamentoGateway.cobrar(chaveTentativa(idCompra, cobranca.numeroTentativa()), cobranca);
        } catch (RuntimeException e) {
            resultado = PagamentoGateway.Resultado.DESCONHECIDO;
        }
        aplicarResultado(idCompra, cobranca.numeroTentativa(), resultado, LocalDateTime.now());
    }

    public void aplicarResultado(UUID idCompra,
                                int numeroTentativa,
                                PagamentoGateway.Resultado resultado,
                                LocalDateTime agora) {

        if (resultado == null || resultado == PagamentoGateway.Resultado.DESCONHECIDO) {
            return;
        }
        transactionTemplate.execute(status -> {
            var encontrada = reservaRepository.findComIngressosById(idCompra);
            if (encontrada.isEmpty()) {
                return null;
            }
            Reserva reserva = encontrada.get();
            if (reserva.getEstado() != EstadoReserva.PROCESSANDO_PAGAMENTO
                    || reserva.getNumeroTentativa() != numeroTentativa) {
                return null;
            }
            switch (resultado) {
                case APROVADO -> {
                    reserva.setEstado(EstadoReserva.CONFIRMANDO);
                    reservaRepository.saveAndFlush(reserva);
                    enviarComando(reserva, ComandoAssento.VENDER);
                }
                case RECUSADO -> {
                    reserva.setEstado(EstadoReserva.COMPENSANDO);
                    reserva.setMotivoCancelamento(MotivoCancelamento.PAGAMENTO_RECUSADO);
                    reservaRepository.saveAndFlush(reserva);
                    enviarComando(reserva, ComandoAssento.LIBERAR);
                }
                case ANULADA, SEM_COBRANCA -> {
                    if (agora.isBefore(reserva.getDataExpiracao())) {
                        reserva.setEstado(EstadoReserva.AGUARDANDO_PAGAMENTO);
                        String chavePagamento = reserva.getChavePagamento();
                        reserva.limparPedidoPagamento();
                        chavePagamentoRepository.deleteByIdReservaAndChave(reserva.getId(), chavePagamento);
                    } else {
                        reserva.setEstado(EstadoReserva.COMPENSANDO);
                        reserva.setMotivoCancelamento(MotivoCancelamento.PRAZO_VENCIDO);
                    }
                    reservaRepository.saveAndFlush(reserva);
                    if (reserva.getEstado() == EstadoReserva.COMPENSANDO) {
                        enviarComando(reserva, ComandoAssento.LIBERAR);
                    }
                }
                default -> { }
            }
            return null;
        });
    }

    public void resolver(UUID idCompra, int numeroTentativa, LocalDateTime agora) {
        PagamentoGateway.Resultado resultado;
        try {
            resultado = pagamentoGateway.resolver(chaveTentativa(idCompra, numeroTentativa));
        } catch (RuntimeException e) {
            return;
        }
        aplicarResultado(idCompra, numeroTentativa, resultado, agora);
    }

    private static String chaveTentativa(UUID idCompra, int numeroTentativa) {
        return idCompra + ":" + numeroTentativa;
    }

    private void enviarComando(Reserva reserva, String tipo) {
        List<Integer> assentos = reserva.getIngressos().stream().map(ingresso -> ingresso.getIdAssento()).toList();
        ComandoAssento comando = ComandoAssento.novo(reserva.getId(), reserva.getIdEvento(), assentos);
        try {
            outboxRepository.save(new OutboxEvent("RESERVA", reserva.getId().toString(), tipo,
                    objectMapper.writeValueAsString(comando)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Falha ao serializar o comando " + tipo, e);
        }
    }
}
