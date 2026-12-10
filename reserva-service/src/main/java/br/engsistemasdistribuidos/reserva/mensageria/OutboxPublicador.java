package br.engsistemasdistribuidos.reserva.mensageria;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import br.engsistemasdistribuidos.reserva.model.OutboxEvent;

/**
 * Publica um evento do Outbox no RabbitMQ e espera a confirmação do broker (publisher confirms, ADR-001).
 *
 * O payload já é o JSON do comando, gravado na transação da reserva. Ele é enviado como bytes, sem passar
 * pelo conversor do RabbitTemplate, com content-type application/json: publicado como String pelo conversor
 * padrão, sairia como text/plain, o consumidor não converteria e o comando iria para a fila de mensagens
 * mortas (docs/mensageria.md). O tipo_evento do Outbox é a routing key.
 */
@Component
public class OutboxPublicador {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublicador.class);

    private final RabbitTemplate rabbitTemplate;
    private final long timeoutConfirmacaoMs;

    public OutboxPublicador(RabbitTemplate rabbitTemplate,
            @Value("${outbox.relay.timeout-confirmacao-ms:5000}") long timeoutConfirmacaoMs) {
        this.rabbitTemplate = rabbitTemplate;
        this.timeoutConfirmacaoMs = timeoutConfirmacaoMs;
    }

    /**
     * Publica o evento como mensagem persistente e espera a confirmação.
     *
     * @return true só se o broker confirmou (ack) e a mensagem foi roteada para pelo menos uma fila.
     *         Com false, o evento deve continuar pendente para ser reenviado.
     * @throws org.springframework.amqp.AmqpException se o broker estiver inacessível.
     */
    public boolean publicar(OutboxEvent evento) {
        String id = evento.getId().toString();
        CorrelationData correlacao = new CorrelationData(id);

        rabbitTemplate.send(MensageriaConfig.EXCHANGE_COMANDOS, evento.getTipoEvento(), montarMensagem(evento),
                correlacao);

        CorrelationData.Confirm confirmacao;
        try {
            confirmacao = correlacao.getFuture().get(timeoutConfirmacaoMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Espera pela confirmação do evento {} interrompida", id);
            return false;
        } catch (TimeoutException e) {
            log.warn("Broker não confirmou o evento {} em {} ms", id, timeoutConfirmacaoMs);
            return false;
        } catch (ExecutionException e) {
            log.warn("Falha ao obter a confirmação do evento {}", id, e.getCause());
            return false;
        }

        if (!confirmacao.isAck()) {
            log.warn("Broker recusou o evento {} (nack): {}", id, confirmacao.getReason());
            return false;
        }
        // Com mandatory, o broker devolve a mensagem que não chegou a nenhuma fila e ainda assim confirma o
        // recebimento. Ela seria perdida; por isso o evento continua pendente.
        ReturnedMessage devolvida = correlacao.getReturned();
        if (devolvida != null) {
            log.warn("Evento {} não foi roteado para nenhuma fila ({} {}, routing key {})", id,
                    devolvida.getReplyCode(), devolvida.getReplyText(), devolvida.getRoutingKey());
            return false;
        }
        return true;
    }

    private Message montarMensagem(OutboxEvent evento) {
        MessageProperties propriedades = new MessageProperties();
        propriedades.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        propriedades.setContentEncoding(StandardCharsets.UTF_8.name());
        propriedades.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        // O id do evento identifica a mensagem: reenvios do mesmo evento têm o mesmo messageId.
        propriedades.setMessageId(evento.getId().toString());
        return MessageBuilder.withBody(evento.getPayload().getBytes(StandardCharsets.UTF_8))
                .andProperties(propriedades)
                .build();
    }
}
