package br.engsistemasdistribuidos.reserva.mensageria;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Topologia dos comandos de assento no RabbitMQ (docs/mensageria.md e ADR-001).
 *
 * Quem declara essa topologia é o Serviço de Eventos e Assentos, mas o Serviço de Reservas declara os mesmos
 * elementos, com os mesmos parâmetros, para não depender da ordem em que os serviços sobem. Sem a fila ligada
 * ao exchange, o broker confirmaria um comando que não chegou a fila nenhuma. Declarar um elemento que já
 * existe com os mesmos parâmetros não muda nada no broker.
 */
@Configuration
public class MensageriaConfig {

    public static final String EXCHANGE_COMANDOS = "ticketflow.assento";
    public static final String FILA_COMANDOS = "evento-assento.comandos";
    public static final String EXCHANGE_MENSAGENS_MORTAS = "ticketflow.assento.dlx";
    public static final String FILA_MENSAGENS_MORTAS = "evento-assento.comandos.dlq";

    @Bean
    public Declarables topologiaComandosAssento() {
        TopicExchange comandos = new TopicExchange(EXCHANGE_COMANDOS, true, false);
        FanoutExchange mensagensMortas = new FanoutExchange(EXCHANGE_MENSAGENS_MORTAS, true, false);

        // Os argumentos precisam ser idênticos aos do Serviço de Eventos e Assentos; se forem diferentes,
        // o broker recusa a declaração (PRECONDITION_FAILED).
        Queue filaComandos = QueueBuilder.durable(FILA_COMANDOS)
                .deadLetterExchange(EXCHANGE_MENSAGENS_MORTAS)
                .build();
        Queue filaMensagensMortas = QueueBuilder.durable(FILA_MENSAGENS_MORTAS).build();

        Binding reservar = BindingBuilder.bind(filaComandos).to(comandos).with(ComandoAssento.RESERVAR);
        Binding vender = BindingBuilder.bind(filaComandos).to(comandos).with(ComandoAssento.VENDER);
        Binding liberar = BindingBuilder.bind(filaComandos).to(comandos).with(ComandoAssento.LIBERAR);
        Binding mortas = BindingBuilder.bind(filaMensagensMortas).to(mensagensMortas);

        return new Declarables(comandos, mensagensMortas, filaComandos, filaMensagensMortas,
                reservar, vender, liberar, mortas);
    }
}
