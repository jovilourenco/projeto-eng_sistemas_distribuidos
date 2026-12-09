package br.engsistemasdistribuidos.reserva;

import static br.engsistemasdistribuidos.reserva.mensageria.MensageriaConfig.FILA_COMANDOS;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import br.engsistemasdistribuidos.reserva.mensageria.ComandoAssento;
import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;

/**
 * Relay do Outbox com RabbitMQ real (Testcontainers, ADR-001): o evento só é marcado como processado depois
 * da confirmação do broker, e nenhum evento se perde enquanto o broker está fora do ar. Requer o Docker.
 *
 * O broker "cai" com rabbitmqctl stop_app: o nó para de aceitar conexões AMQP, mas o container e a porta
 * mapeada continuam os mesmos, e o start_app traz o broker de volta no mesmo endereço.
 */
@SpringBootTest(properties = {
        "outbox.relay.intervalo-ms=500",
        "outbox.relay.timeout-confirmacao-ms=2000",
        "spring.rabbitmq.connection-timeout=2s"
})
@Testcontainers
class OutboxRelayIntegrationTest {

    private static final long ESPERA_MS = 30_000;

    // Usuário "postgres": a migration do outbox faz GRANT para esse papel.
    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15").withUsername("postgres");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7")).withExposedPorts(6379);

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
    void comBrokerNoAr_publicaJsonPersistenteEMarcaProcessado() {
        UUID idMensagem = UUID.randomUUID();
        OutboxEvent evento = gravarNoOutbox(ComandoAssento.RESERVAR, idMensagem);

        aguardar(() -> processado(evento.getId()), "evento marcado como processado");

        Message mensagem = receberComando(evento.getId());
        assertThat(mensagem.getMessageProperties().getReceivedRoutingKey()).isEqualTo(ComandoAssento.RESERVAR);
        assertThat(mensagem.getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(mensagem.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(new String(mensagem.getBody(), StandardCharsets.UTF_8)).isEqualTo(evento.getPayload());
    }

    @Test
    void comBrokerForaDoAr_eventosFicamPendentesESaoPublicadosNaOrdemQuandoEleVolta() throws Exception {
        pararBroker();
        OutboxEvent reservar;
        OutboxEvent liberar;
        try {
            reservar = gravarNoOutbox(ComandoAssento.RESERVAR, UUID.randomUUID());
            Thread.sleep(10); // data_criacao diferente: o relay publica do mais antigo para o mais novo
            liberar = gravarNoOutbox(ComandoAssento.LIBERAR, UUID.randomUUID());

            // Vários ciclos do relay (intervalo de 500 ms) com o broker fora do ar.
            Thread.sleep(4_000);

            assertThat(processado(reservar.getId())).isFalse();
            assertThat(processado(liberar.getId())).isFalse();
        } finally {
            iniciarBroker();
        }

        aguardar(() -> processado(reservar.getId()) && processado(liberar.getId()),
                "eventos publicados depois da volta do broker");

        List<String> ordem = receberComandos(reservar.getId(), liberar.getId());
        assertThat(ordem).containsExactly(reservar.getId().toString(), liberar.getId().toString());
    }

    // ---- Apoio aos testes ----

    // Grava um comando no formato do Serviço de Reservas, como o ReservaServiceImpl faz.
    private OutboxEvent gravarNoOutbox(String tipo, UUID idMensagem) {
        UUID idCompra = UUID.randomUUID();
        String payload = """
                {"idMensagem":"%s","idCompra":"%s","idEvento":1,"idAssentos":[7,8],"dataHora":"2026-12-07T21:30:00.123456Z"}"""
                .formatted(idMensagem, idCompra);
        return outboxRepository.save(new OutboxEvent("RESERVA", idCompra.toString(), tipo, payload));
    }

    private boolean processado(UUID id) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT processado FROM reserva.outbox_event WHERE id = ?", Boolean.class, id));
    }

    private void pararBroker() throws Exception {
        ExecResult resultado = rabbitmq.execInContainer("rabbitmqctl", "stop_app");
        assertThat(resultado.getExitCode()).as(resultado.getStderr()).isZero();
    }

    private void iniciarBroker() throws Exception {
        ExecResult resultado = rabbitmq.execInContainer("rabbitmqctl", "start_app");
        assertThat(resultado.getExitCode()).as(resultado.getStderr()).isZero();
    }

    private void aguardar(BooleanSupplier condicao, String descricao) {
        long limite = System.currentTimeMillis() + ESPERA_MS;
        while (System.currentTimeMillis() < limite) {
            if (condicao.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrompido aguardando: " + descricao, e);
            }
        }
        throw new AssertionError("Tempo esgotado aguardando: " + descricao);
    }

    // Lê a fila de comandos até encontrar a mensagem do evento informado.
    private Message receberComando(UUID idEvento) {
        long limite = System.currentTimeMillis() + ESPERA_MS;
        while (System.currentTimeMillis() < limite) {
            Message mensagem = rabbitTemplate.receive(FILA_COMANDOS, 1_000);
            if (mensagem != null && idEvento.toString().equals(mensagem.getMessageProperties().getMessageId())) {
                return mensagem;
            }
        }
        throw new AssertionError("Comando do evento " + idEvento + " não chegou à fila " + FILA_COMANDOS);
    }

    // Lê a fila de comandos até encontrar as mensagens dos eventos informados e devolve a ordem de chegada.
    private List<String> receberComandos(UUID... idsEventos) {
        List<String> esperados = new ArrayList<>();
        for (UUID id : idsEventos) {
            esperados.add(id.toString());
        }
        List<String> recebidos = new ArrayList<>();
        long limite = System.currentTimeMillis() + ESPERA_MS;
        while (recebidos.size() < esperados.size() && System.currentTimeMillis() < limite) {
            Message mensagem = rabbitTemplate.receive(FILA_COMANDOS, 1_000);
            if (mensagem != null && esperados.contains(mensagem.getMessageProperties().getMessageId())) {
                recebidos.add(mensagem.getMessageProperties().getMessageId());
            }
        }
        return recebidos;
    }
}
