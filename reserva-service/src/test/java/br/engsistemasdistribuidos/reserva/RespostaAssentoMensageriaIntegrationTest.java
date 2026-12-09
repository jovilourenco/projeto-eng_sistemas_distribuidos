package br.engsistemasdistribuidos.reserva;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import br.engsistemasdistribuidos.reserva.mensageria.RespostaAssento;
import br.engsistemasdistribuidos.reserva.mensageria.RespostaAssentoMensageriaConfig;
import br.engsistemasdistribuidos.reserva.mensageria.ValorAssento;
import br.engsistemasdistribuidos.reserva.model.EstadoReserva;
import br.engsistemasdistribuidos.reserva.model.TipoIngresso;
import br.engsistemasdistribuidos.reserva.repository.ReservaRepository;
import br.engsistemasdistribuidos.reserva.service.ReservaService;

@SpringBootTest(properties = "reserva.mensageria.habilitada=true")
@Testcontainers
class RespostaAssentoMensageriaIntegrationTest {

    private static final AtomicInteger SEQUENCIA = new AtomicInteger(20_000);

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
    private ReservaService reservaService;

    @Autowired
    private ReservaRepository reservaRepository;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Test
    void respostaReservadaRecebidaPeloRabbitAvancaReserva() throws InterruptedException {
        int idAssento = SEQUENCIA.incrementAndGet();
        UUID idCompra = reservaService.criarReserva(UUID.randomUUID().toString(), 1, List.of(idAssento),
                SEQUENCIA.incrementAndGet(), TipoIngresso.INTEIRA).reserva().getId();
        RespostaAssento resposta = resposta(idCompra, idAssento, "assento.reservado",
                List.of(new ValorAssento(idAssento, new BigDecimal("250.00"))));

        rabbitTemplate.convertAndSend(RespostaAssentoMensageriaConfig.EXCHANGE_RESPOSTAS,
                resposta.tipo(), resposta);

        for (int tentativa = 0; tentativa < 100; tentativa++) {
            var reserva = reservaRepository.findComIngressosById(idCompra).orElseThrow();
            if (reserva.getEstado() == EstadoReserva.AGUARDANDO_PAGAMENTO) {
                assertThat(reserva.getValorTotal()).isEqualByComparingTo("250.00");
                return;
            }
            Thread.sleep(100);
        }
        assertThat(reservaRepository.findComIngressosById(idCompra).orElseThrow().getEstado())
                .isEqualTo(EstadoReserva.AGUARDANDO_PAGAMENTO);
    }

    @Test
    void respostaComRoutingKeyDivergenteVaiParaFilaDeMensagensMortas() {
        int idAssento = SEQUENCIA.incrementAndGet();
        UUID idCompra = reservaService.criarReserva(UUID.randomUUID().toString(), 1, List.of(idAssento),
                SEQUENCIA.incrementAndGet(), TipoIngresso.INTEIRA).reserva().getId();
        RespostaAssento resposta = resposta(idCompra, idAssento, "assento.reservado",
                List.of(new ValorAssento(idAssento, new BigDecimal("250.00"))));

        rabbitTemplate.convertAndSend(RespostaAssentoMensageriaConfig.EXCHANGE_RESPOSTAS,
                "assento.indisponivel", resposta);

        var mensagem = rabbitTemplate.receive(RespostaAssentoMensageriaConfig.FILA_MENSAGENS_MORTAS, 10_000);
        assertThat(mensagem).isNotNull();
        assertThat(reservaRepository.findComIngressosById(idCompra).orElseThrow().getEstado())
                .isEqualTo(EstadoReserva.INICIADA);
    }

    private static RespostaAssento resposta(UUID idCompra, int idAssento, String tipo, List<ValorAssento> valores) {
        return new RespostaAssento(UUID.randomUUID(), UUID.randomUUID(), idCompra, List.of(idAssento),
                tipo, valores, Instant.now());
    }
}
