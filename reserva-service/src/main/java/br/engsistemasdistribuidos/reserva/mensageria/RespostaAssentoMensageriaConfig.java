package br.engsistemasdistribuidos.reserva.mensageria;

import java.util.Map;

import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.EnableRabbit;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConversionException;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.amqp.RabbitProperties;
import org.springframework.boot.autoconfigure.amqp.RabbitRetryTemplateCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.policy.SimpleRetryPolicy;

import com.fasterxml.jackson.databind.ObjectMapper;

@EnableRabbit
@Configuration
@ConditionalOnProperty(name = "reserva.mensageria.habilitada", havingValue = "true")
public class RespostaAssentoMensageriaConfig {

    public static final String EXCHANGE_RESPOSTAS = "ticketflow.reserva";
    public static final String EXCHANGE_COMANDOS = "ticketflow.assento";
    public static final String EXCHANGE_MENSAGENS_MORTAS = "ticketflow.reserva.dlx";
    public static final String FILA_RESPOSTAS = "reserva.assento.respostas";
    public static final String FILA_MENSAGENS_MORTAS = "reserva.assento.respostas.dlq";

    @Bean
    public Declarables topologiaRespostas() {
        TopicExchange comandos = new TopicExchange(EXCHANGE_COMANDOS, true, false);
        TopicExchange respostas = new TopicExchange(EXCHANGE_RESPOSTAS, true, false);
        FanoutExchange mensagensMortas = new FanoutExchange(EXCHANGE_MENSAGENS_MORTAS, true, false);
        Queue filaRespostas = QueueBuilder.durable(FILA_RESPOSTAS)
                .deadLetterExchange(EXCHANGE_MENSAGENS_MORTAS).build();
        Queue filaMensagensMortas = QueueBuilder.durable(FILA_MENSAGENS_MORTAS).build();
        return new Declarables(comandos, respostas, mensagensMortas, filaRespostas, filaMensagensMortas,
                BindingBuilder.bind(filaRespostas).to(respostas).with("assento.#"),
                BindingBuilder.bind(filaMensagensMortas).to(mensagensMortas));
    }

    @Bean
    public RabbitRetryTemplateCustomizer naoRepetirMensagensInvalidas(RabbitProperties propriedades) {
        int tentativas = propriedades.getListener().getSimple().getRetry().getMaxAttempts();
        return (alvo, retryTemplate) -> {
            if (alvo == RabbitRetryTemplateCustomizer.Target.LISTENER) {
                retryTemplate.setRetryPolicy(new SimpleRetryPolicy(tentativas, Map.of(
                        AmqpRejectAndDontRequeueException.class, false,
                        MessageConversionException.class, false), true, true));
            }
        };
    }

    @Bean
    public MessageConverter conversorRespostaAssento(ObjectMapper objectMapper) {
        Jackson2JsonMessageConverter conversor = new Jackson2JsonMessageConverter(objectMapper);
        conversor.setAlwaysConvertToInferredType(true);
        return conversor;
    }
}
