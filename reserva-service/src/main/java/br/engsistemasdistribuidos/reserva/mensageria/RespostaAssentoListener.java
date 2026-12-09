package br.engsistemasdistribuidos.reserva.mensageria;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import br.engsistemasdistribuidos.reserva.service.RespostaAssentoService;

@Component
@ConditionalOnProperty(name = "reserva.mensageria.habilitada", havingValue = "true")
public class RespostaAssentoListener {

    private final RespostaAssentoService service;

    public RespostaAssentoListener(RespostaAssentoService service) {
        this.service = service;
    }

    @RabbitListener(queues = "reserva.assento.respostas")
    public void receber(RespostaAssento resposta, @Header(AmqpHeaders.RECEIVED_ROUTING_KEY) String tipo) {
        if (resposta == null || !tipo.equals(resposta.tipo())) {
            throw new AmqpRejectAndDontRequeueException("Tipo de resposta diverge da routing key: " + tipo);
        }
        try {
            service.processar(resposta);
        } catch (IllegalArgumentException e) {
            throw new AmqpRejectAndDontRequeueException("Resposta de assento inválida", e);
        }
    }
}
