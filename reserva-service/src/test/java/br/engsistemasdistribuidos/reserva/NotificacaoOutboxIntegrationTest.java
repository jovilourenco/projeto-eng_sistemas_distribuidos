package br.engsistemasdistribuidos.reserva;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;

/** O evento de conclusão não pode bloquear os comandos de compras seguintes no Outbox. */
@SpringBootTest(properties = "outbox.relay.intervalo-ms=500")
@Testcontainers
class NotificacaoOutboxIntegrationTest {

    private static final String FILA_NOTIFICACOES = "notificacao.compra.concluida";

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15").withUsername("postgres");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7"))
            .withExposedPorts(6379);

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:3-management");

    @Autowired
    private OutboxEventRepository outboxRepository;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void conclusaoEComandoSeguinteSaoRoteadosSemBloqueio() {
        UUID compraConcluida = UUID.randomUUID();
        String payload = "{\"idCompra\":\"" + compraConcluida + "\",\"idEvento\":7,\"idUsuario\":1}";
        OutboxEvent conclusao = outboxRepository.save(new OutboxEvent(
                "RESERVA", compraConcluida.toString(), "compra.concluida", payload));
        OutboxEvent comandoSeguinte = outboxRepository.save(new OutboxEvent(
                "RESERVA", UUID.randomUUID().toString(), "assento.reservar", "{\"idCompra\":\"seguinte\"}"));

        long limite = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < limite
                && (!processado(conclusao.getId()) || !processado(comandoSeguinte.getId()))) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }

        assertThat(processado(conclusao.getId())).isTrue();
        assertThat(processado(comandoSeguinte.getId())).isTrue();

        Message notificacao = rabbitTemplate.receive(FILA_NOTIFICACOES, 1_000);
        assertThat(notificacao).isNotNull();
        assertThat(notificacao.getMessageProperties().getReceivedRoutingKey()).isEqualTo("compra.concluida");
        assertThat(new String(notificacao.getBody(), StandardCharsets.UTF_8)).isEqualTo(payload);
    }

    private boolean processado(UUID id) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT processado FROM reserva.outbox_event WHERE id = ?", Boolean.class, id));
    }
}
