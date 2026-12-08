package br.engsistemasdistribuidos.reserva.scheduler;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import br.engsistemasdistribuidos.reserva.mensageria.OutboxPublicador;
import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;

/**
 * Relay do Transactional Outbox (ADR-001): publica no RabbitMQ os eventos pendentes, do mais antigo para o
 * mais novo, e só os marca como processados depois da confirmação do broker.
 *
 * Se um evento não for confirmado (broker fora do ar, nack, mensagem não roteada ou tempo esgotado), o ciclo
 * para ali: o evento e os seguintes continuam pendentes e são reenviados no próximo ciclo, na mesma ordem.
 * Assim nenhum evento se perde com o broker caído e um comando assento.liberar não passa na frente do
 * assento.reservar da mesma compra.
 *
 * A entrega é "pelo menos uma vez": se o serviço cair entre a confirmação e a gravação da flag, o evento é
 * publicado de novo. Os comandos são idempotentes (docs/mensageria.md), então a repetição é segura.
 */
@Component
public class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxEventRepository outboxRepository;
    private final OutboxPublicador publicador;
    private final int lote;

    public OutboxRelayScheduler(OutboxEventRepository outboxRepository, OutboxPublicador publicador,
            @Value("${outbox.relay.lote:100}") int lote) {
        this.outboxRepository = outboxRepository;
        this.publicador = publicador;
        this.lote = lote;
    }

    @Scheduled(fixedDelayString = "${outbox.relay.intervalo-ms:5000}")
    public void processarOutbox() {
        List<OutboxEvent> eventosPendentes =
                outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc(PageRequest.of(0, lote));

        if (eventosPendentes.isEmpty()) {
            return;
        }

        log.info("Encontrados {} eventos no Outbox para publicar.", eventosPendentes.size());

        for (OutboxEvent evento : eventosPendentes) {
            if (!publicar(evento)) {
                return;
            }
            try {
                evento.setProcessado(true);
                outboxRepository.save(evento);
                log.info("Evento {} ({}) publicado e confirmado pelo broker.", evento.getId(), evento.getTipoEvento());
            } catch (Exception e) {
                // A mensagem já está no broker, mas a flag não foi gravada: o evento será publicado de novo no
                // próximo ciclo. Os consumidores são idempotentes.
                log.error("Evento {} publicado, mas não foi marcado como processado; será reenviado.",
                        evento.getId(), e);
                return;
            }
        }
    }

    // Publica e espera a confirmação. Qualquer falha deixa o evento pendente.
    private boolean publicar(OutboxEvent evento) {
        try {
            if (publicador.publicar(evento)) {
                return true;
            }
            log.warn("Evento {} sem confirmação do broker; fica pendente para o próximo ciclo.", evento.getId());
        } catch (Exception e) {
            log.warn("Broker indisponível ao publicar o evento {}; fica pendente para o próximo ciclo: {}",
                    evento.getId(), e.getMessage());
        }
        return false;
    }
}
