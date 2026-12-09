package br.engsistemasdistribuidos.reserva.service.impl;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import br.engsistemasdistribuidos.reserva.mensageria.ComandoAssento;
import br.engsistemasdistribuidos.reserva.mensageria.RespostaAssento;
import br.engsistemasdistribuidos.reserva.mensageria.ValorAssento;
import br.engsistemasdistribuidos.reserva.model.EstadoReserva;
import br.engsistemasdistribuidos.reserva.model.MotivoCancelamento;
import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.model.Reserva;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;
import br.engsistemasdistribuidos.reserva.repository.ReservaRepository;
import br.engsistemasdistribuidos.reserva.service.RespostaAssentoService;

@Service
public class RespostaAssentoServiceImpl implements RespostaAssentoService {

    private static final Logger log = LoggerFactory.getLogger(RespostaAssentoServiceImpl.class);
    private static final BigDecimal VALOR_MAXIMO = new BigDecimal("99999999.99");
    private static final int MAX_TENTATIVAS = 3;

    // Só remove as travas cujo dono ainda é a compra cancelada.
    private static final RedisScript<Long> LIBERAR_ASSENTOS = new DefaultRedisScript<>("""
            local removidas = 0
            for _, chave in ipairs(KEYS) do
              if redis.call('get', chave) == ARGV[1] then
                removidas = removidas + redis.call('del', chave)
              end
            end
            return removidas
            """, Long.class);

    private static final RedisScript<Long> PROTEGER_ASSENTOS_VENDIDOS = new DefaultRedisScript<>("""
            for _, chave in ipairs(KEYS) do
              local dono = redis.call('get', chave)
              if dono and dono ~= ARGV[1] then return 0 end
            end
            for _, chave in ipairs(KEYS) do
              redis.call('set', chave, ARGV[1])
            end
            return 1
            """, Long.class);

    private enum AcaoTrava { NENHUMA, LIBERAR, PROTEGER }

    private final ReservaRepository reservaRepository;
    private final TransactionTemplate transactionTemplate;
    private final StringRedisTemplate redisTemplate;
    private final OutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<PagamentoSagaService> pagamentoSagaProvider;

    public RespostaAssentoServiceImpl(ReservaRepository reservaRepository,
                                      TransactionTemplate transactionTemplate,
                                      StringRedisTemplate redisTemplate, OutboxEventRepository outboxRepository,
                                      ObjectMapper objectMapper,
                                      ObjectProvider<PagamentoSagaService> pagamentoSagaProvider) {
        this.reservaRepository = reservaRepository;
        this.transactionTemplate = transactionTemplate;
        this.redisTemplate = redisTemplate;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.pagamentoSagaProvider = pagamentoSagaProvider;
    }

    @Override
    public void processar(RespostaAssento resposta) {
        Map<Integer, BigDecimal> valores = validarResposta(resposta);
        for (int tentativa = 1; tentativa <= MAX_TENTATIVAS; tentativa++) {
            try {
                AcaoTrava acaoTrava = transactionTemplate.execute(status -> {
                    var encontrada = reservaRepository.findComIngressosById(resposta.idCompra());
                    if (encontrada.isEmpty()) {
                        log.warn("Resposta de assento para compra desconhecida {}", resposta.idCompra());
                        return AcaoTrava.NENHUMA;
                    }

                    return aplicarResposta(encontrada.get(), resposta, valores);
                });
                switch (acaoTrava) {
                    case LIBERAR -> liberar(resposta);
                    case PROTEGER -> proteger(resposta);
                    case NENHUMA -> { }
                }
                if (resposta.tipo().equals("assento.reservado")) {
                    PagamentoSagaService pagamentoSaga = pagamentoSagaProvider.getIfAvailable();
                    if (pagamentoSaga != null) {
                        pagamentoSaga.executar(resposta.idCompra());
                    }
                }
                return;
            } catch (ObjectOptimisticLockingFailureException e) {
                if (tentativa == MAX_TENTATIVAS) {
                    throw e;
                }
                // Cada tentativa abre uma transação e lê o estado confirmado mais recente.
            }
        }
    }

    private AcaoTrava aplicarResposta(Reserva reserva, RespostaAssento resposta,
                                     Map<Integer, BigDecimal> valores) {
        Set<Integer> assentosCompra = new HashSet<>();
        for (var ingresso : reserva.getIngressos()) {
            assentosCompra.add(ingresso.getIdAssento());
        }
        if (!assentosCompra.equals(new HashSet<>(resposta.idAssentos()))) {
            throw new IllegalArgumentException("Assentos da resposta não correspondem à compra");
        }

        return switch (resposta.tipo()) {
            case "assento.reservado" -> confirmarReserva(reserva, valores);
            case "assento.indisponivel" -> cancelarPorAssentoIndisponivel(reserva);
            case "assento.liberado" -> concluirCompensacao(reserva);
            case "assento.vendido" -> concluirVenda(reserva);
            case "assento.venda_recusada" -> sinalizarIntervencao(reserva, EstadoReserva.CONFIRMANDO);
            case "assento.liberacao_recusada" -> sinalizarIntervencao(reserva, EstadoReserva.COMPENSANDO);
            default -> throw new IllegalArgumentException("Tipo de resposta de assento inválido");
        };
    }

    private AcaoTrava confirmarReserva(Reserva reserva, Map<Integer, BigDecimal> valores) {
        if (reserva.getEstado() != EstadoReserva.INICIADA) {
            if (reserva.getEstado() == EstadoReserva.COMPENSANDO
                    || reserva.getEstado() == EstadoReserva.CANCELADA) {
                enviarLiberacao(reserva);
            }
            return AcaoTrava.NENHUMA;
        }

        BigDecimal valorTotal = BigDecimal.ZERO;
        for (var ingresso : reserva.getIngressos()) {
            BigDecimal valor = valores.get(ingresso.getIdAssento());
            ingresso.setValor(valor);
            valorTotal = valorTotal.add(valor);
        }
        reserva.setValorTotal(valorTotal);
        reserva.setEstado(EstadoReserva.AGUARDANDO_PAGAMENTO);
        reservaRepository.saveAndFlush(reserva);
        return AcaoTrava.NENHUMA;
    }

    private AcaoTrava cancelarPorAssentoIndisponivel(Reserva reserva) {
        if (reserva.getEstado() == EstadoReserva.INICIADA) {
            reserva.setEstado(EstadoReserva.CANCELADA);
            reserva.setMotivoCancelamento(MotivoCancelamento.ASSENTO_INDISPONIVEL);
            reservaRepository.saveAndFlush(reserva);
            return AcaoTrava.LIBERAR;
        }
        // Uma resposta repetida pode concluir a limpeza se o Redis falhou antes.
        return reserva.getEstado() == EstadoReserva.CANCELADA
                && reserva.getMotivoCancelamento() == MotivoCancelamento.ASSENTO_INDISPONIVEL
                ? AcaoTrava.LIBERAR : AcaoTrava.NENHUMA;
    }

    private AcaoTrava concluirCompensacao(Reserva reserva) {
        if (reserva.getEstado() == EstadoReserva.COMPENSANDO) {
            reserva.setEstado(EstadoReserva.CANCELADA);
            reservaRepository.saveAndFlush(reserva);
            return AcaoTrava.LIBERAR;
        }
        return reserva.getEstado() == EstadoReserva.CANCELADA
                ? AcaoTrava.LIBERAR : AcaoTrava.NENHUMA;
    }

    private AcaoTrava concluirVenda(Reserva reserva) {
        if (reserva.getEstado() == EstadoReserva.CONFIRMANDO) {
            reserva.setEstado(EstadoReserva.CONCLUIDA);
            reservaRepository.saveAndFlush(reserva);
            enviarConclusao(reserva);
            return AcaoTrava.PROTEGER;
        }
        return reserva.getEstado() == EstadoReserva.CONCLUIDA
                ? AcaoTrava.PROTEGER : AcaoTrava.NENHUMA;
    }

    private AcaoTrava sinalizarIntervencao(Reserva reserva, EstadoReserva estadoEsperado) {
        if (reserva.getEstado() == estadoEsperado && !reserva.isIntervencaoManual()) {
            reserva.setIntervencaoManual(true);
            reservaRepository.saveAndFlush(reserva);
        }
        return AcaoTrava.NENHUMA;
    }

    private void enviarLiberacao(Reserva reserva) {
        List<Integer> assentos = reserva.getIngressos().stream().map(ingresso -> ingresso.getIdAssento()).toList();
        ComandoAssento comando = ComandoAssento.novo(reserva.getId(), reserva.getIdEvento(), assentos);
        try {
            outboxRepository.save(new OutboxEvent("RESERVA", reserva.getId().toString(), ComandoAssento.LIBERAR,
                    objectMapper.writeValueAsString(comando)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Falha ao serializar o comando " + ComandoAssento.LIBERAR, e);
        }
    }

    private void enviarConclusao(Reserva reserva) {
        try {
            String payload = objectMapper.writeValueAsString(Map.of(
                    "idCompra", reserva.getId(), "idEvento", reserva.getIdEvento(),
                    "idUsuario", reserva.getIdUsuario()));
            outboxRepository.save(new OutboxEvent("RESERVA", reserva.getId().toString(),
                    "compra.concluida", payload));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Falha ao serializar o evento compra.concluida", e);
        }
    }

    private Map<Integer, BigDecimal> validarResposta(RespostaAssento resposta) {
        // Valida os identificadores da resposta de assento.
        if (resposta == null
                || resposta.idMensagem() == null
                || resposta.idComando() == null
                || resposta.idCompra() == null
                || resposta.dataHora() == null
                || resposta.idAssentos() == null
                || resposta.idAssentos().isEmpty()
                || resposta.idAssentos().size() > 4
                || resposta.idAssentos().stream().anyMatch(id -> id == null || id <= 0)
                || new HashSet<>(resposta.idAssentos()).size() != resposta.idAssentos().size()) {
            throw new IllegalArgumentException("Identificadores da resposta de assento inválidos");
        }

        // Valida o tipo da resposta de assento.
        if (!"assento.reservado".equals(resposta.tipo())
                && !"assento.indisponivel".equals(resposta.tipo())
                && !"assento.liberado".equals(resposta.tipo())
                && !"assento.vendido".equals(resposta.tipo())
                && !"assento.venda_recusada".equals(resposta.tipo())
                && !"assento.liberacao_recusada".equals(resposta.tipo())) {
            throw new IllegalArgumentException("Tipo de resposta de assento inválido");
        }

        // Apenas assento.reservado informa valores.
        if (!"assento.reservado".equals(resposta.tipo())) {
            if (resposta.valores() != null) {
                throw new IllegalArgumentException("Resposta de assento indisponível não deve conter valores");
            }
            return Map.of();
        }


        if (resposta.valores() == null
                || resposta.valores().size() != resposta.idAssentos().size()) {
            throw new IllegalArgumentException("Valores da resposta de assento incompletos");
        }

        // Valida cada valor e rejeita identificadores de assento repetidos.
        Map<Integer, BigDecimal> valores = new HashMap<>();
        for (ValorAssento item : resposta.valores()) {
            if (item == null
                    || item.idAssento() == null
                    || item.valor() == null
                    || item.valor().signum() < 0
                    || item.valor().scale() > 2
                    || item.valor().compareTo(VALOR_MAXIMO) > 0
                    || valores.putIfAbsent(item.idAssento(), item.valor()) != null) {
                throw new IllegalArgumentException("Valor de assento inválido ou assento repetido");
            }
        }

        if (!valores.keySet().equals(new HashSet<>(resposta.idAssentos()))) {
            throw new IllegalArgumentException("Valores não correspondem aos assentos da resposta");
        }

        return valores;
    }

    private void liberar(RespostaAssento resposta) {
        List<String> chaves = resposta.idAssentos().stream().map(id -> "assento:trava:" + id).toList();
        try {
            redisTemplate.execute(LIBERAR_ASSENTOS, chaves, resposta.idCompra().toString());
        } catch (DataAccessException e) {
            // As travas expiram sozinhas; uma resposta repetida tenta a remoção novamente.
            log.warn("Redis indisponível; travas da reserva {} expiram pela validade", resposta.idCompra(), e);
        }
    }

    private void proteger(RespostaAssento resposta) {
        List<String> chaves = resposta.idAssentos().stream().map(id -> "assento:trava:" + id).toList();
        Long protegidos = redisTemplate.execute(PROTEGER_ASSENTOS_VENDIDOS, chaves,
                resposta.idCompra().toString());
        if (!Long.valueOf(1).equals(protegidos)) {
            throw new IllegalStateException("Não foi possível proteger os assentos vendidos da compra "
                    + resposta.idCompra());
        }
    }
}
