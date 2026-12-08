package br.engsistemasdistribuidos.reserva.scheduler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import br.engsistemasdistribuidos.reserva.service.ReservaService;

/** Dispara a expiração das compras não pagas dentro do prazo (ADR-002, item 7). */
@Component
public class ExpiracaoReservaScheduler {

    private static final Logger log = LoggerFactory.getLogger(ExpiracaoReservaScheduler.class);

    private final ReservaService reservaService;

    public ExpiracaoReservaScheduler(ReservaService reservaService) {
        this.reservaService = reservaService;
    }

    // Intervalo em formato ISO-8601 (PT30S): o formato "30s" não é aceito pelo @Scheduled.
    // 30 s em produção; nos testes de carga, use RESERVA_EXPIRACAO_INTERVALO=PT2S.
    @Scheduled(fixedDelayString = "${reserva.expiracao.intervalo:PT30S}")
    public void expirarVencidas() {
        int expiradas = reservaService.expirarReservasVencidas();
        if (expiradas > 0) {
            log.info("{} reserva(s) expirada(s); comando assento.liberar gravado no Outbox.", expiradas);
        }
    }
}
