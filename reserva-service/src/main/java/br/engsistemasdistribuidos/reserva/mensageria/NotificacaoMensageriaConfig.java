package br.engsistemasdistribuidos.reserva.mensageria;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Destino durável para o evento de conclusão até o Serviço de Notificações assumir seu consumo. */
@Configuration
public class NotificacaoMensageriaConfig {

    public static final String FILA_COMPRA_CONCLUIDA = "notificacao.compra.concluida";
    public static final String EVENTO_COMPRA_CONCLUIDA = "compra.concluida";

    @Bean
    public Declarables topologiaCompraConcluida() {
        // O relay da #49 publica todo o Outbox em ticketflow.assento e interrompe o lote quando não há rota.
        // Declarar este destino na #50 preserva os comandos seguintes sem alterar o publicador da #49.
        TopicExchange exchange = new TopicExchange(MensageriaConfig.EXCHANGE_COMANDOS, true, false);
        Queue fila = QueueBuilder.durable(FILA_COMPRA_CONCLUIDA).build();
        Binding binding = BindingBuilder.bind(fila).to(exchange).with(EVENTO_COMPRA_CONCLUIDA);
        return new Declarables(exchange, fila, binding);
    }
}
