package br.engsistemasdistribuidos.reserva.scheduler;

import static br.engsistemasdistribuidos.reserva.mensageria.RespostaAssentoMensageriaConfig.EXCHANGE_COMANDOS;

import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "reserva.mensageria.habilitada", havingValue = "true")
public class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);
    private final OutboxEventRepository outboxRepository;
    private final RabbitTemplate rabbitTemplate;

    public OutboxRelayScheduler(OutboxEventRepository outboxRepository, RabbitTemplate rabbitTemplate) {
        this.outboxRepository = outboxRepository;
        this.rabbitTemplate = rabbitTemplate;
    }

    // Roda a cada 5000 milissegundos (5 segundos)
    @Scheduled(fixedDelay = 5000)
    public void processarOutbox() {
        List<OutboxEvent> eventosPendentes = outboxRepository.findByProcessadoFalseOrderByDataCriacaoAsc();

        if (eventosPendentes.isEmpty()) {
            return; // Nada a fazer
        }

        log.info("Encontrados {} eventos no Outbox para processar.", eventosPendentes.size());

        for (OutboxEvent evento : eventosPendentes) {
            try {
                Message mensagem = MessageBuilder.withBody(evento.getPayload().getBytes(StandardCharsets.UTF_8))
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                        .build();
                CorrelationData confirmacao = new CorrelationData(evento.getId().toString());
                rabbitTemplate.send(EXCHANGE_COMANDOS, evento.getTipoEvento(), mensagem, confirmacao);

                var resultado = confirmacao.getFuture().get(5, TimeUnit.SECONDS);
                if (!resultado.isAck() || confirmacao.getReturned() != null) {
                    throw new IllegalStateException("Comando não confirmado pelo RabbitMQ: " + evento.getId());
                }

                evento.setProcessado(true);
                outboxRepository.save(evento);
                log.info("Evento {} processado com sucesso.", evento.getId());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.error("Publicação interrompida para evento {}", evento.getId(), e);
                return;
            } catch (Exception e) {
                log.error("Erro ao enviar evento {}", evento.getId(), e);
            }
        }
    }
}
