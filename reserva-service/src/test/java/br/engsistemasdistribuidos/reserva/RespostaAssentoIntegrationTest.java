package br.engsistemasdistribuidos.reserva;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.jayway.jsonpath.JsonPath;

import br.engsistemasdistribuidos.reserva.mensageria.RespostaAssento;
import br.engsistemasdistribuidos.reserva.mensageria.ValorAssento;
import br.engsistemasdistribuidos.reserva.model.EstadoReserva;
import br.engsistemasdistribuidos.reserva.model.MotivoCancelamento;
import br.engsistemasdistribuidos.reserva.model.StatusReserva;
import br.engsistemasdistribuidos.reserva.model.TipoIngresso;
import br.engsistemasdistribuidos.reserva.repository.ReservaRepository;
import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;
import br.engsistemasdistribuidos.reserva.service.ReservaService;
import br.engsistemasdistribuidos.reserva.service.RespostaAssentoService;

@SpringBootTest
@Testcontainers
class RespostaAssentoIntegrationTest {

    private static final AtomicInteger SEQUENCIA = new AtomicInteger(10_000);

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15").withUsername("postgres");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7")).withExposedPorts(6379);

    @Autowired
    private ReservaService reservaService;

    @Autowired
    private RespostaAssentoService respostaAssentoService;

    @Autowired
    private ReservaRepository reservaRepository;

    @Autowired
    private OutboxEventRepository outboxRepository;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    void assentoReservado_gravaPrimeirosValoresEAvancaCompra() {
        List<Integer> assentos = List.of(SEQUENCIA.incrementAndGet(), SEQUENCIA.incrementAndGet());
        UUID idCompra = reservaService.criarReserva(UUID.randomUUID().toString(), 1, assentos,
                SEQUENCIA.incrementAndGet(), TipoIngresso.INTEIRA).reserva().getId();

        respostaAssentoService.processar(new RespostaAssento(UUID.randomUUID(), UUID.randomUUID(), idCompra,
                assentos, "assento.reservado", List.of(
                        new ValorAssento(assentos.get(0), new BigDecimal("250.00")),
                        new ValorAssento(assentos.get(1), new BigDecimal("180.00"))), Instant.now()));

        var reserva = reservaRepository.findComIngressosById(idCompra).orElseThrow();
        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.AGUARDANDO_PAGAMENTO);
        assertThat(reserva.getStatus()).isEqualTo(StatusReserva.RESERVADA);
        assertThat(reserva.getValorTotal()).isEqualByComparingTo("430.00");
        assertThat(reserva.getIngressos()).extracting(ingresso -> ingresso.getValor())
                .containsExactly(new BigDecimal("250.00"), new BigDecimal("180.00"));
    }

    @Test
    void assentoIndisponivel_cancelaELiberaSomenteTravasDaCompra() {
        List<Integer> assentos = List.of(SEQUENCIA.incrementAndGet(), SEQUENCIA.incrementAndGet());
        UUID idCompra = reservaService.criarReserva(UUID.randomUUID().toString(), 1, assentos,
                SEQUENCIA.incrementAndGet(), TipoIngresso.INTEIRA).reserva().getId();
        String outraCompra = UUID.randomUUID().toString();
        redisTemplate.opsForValue().set("assento:trava:" + assentos.get(1), outraCompra);

        respostaAssentoService.processar(resposta(idCompra, assentos, "assento.indisponivel", null));

        var reserva = reservaRepository.findComIngressosById(idCompra).orElseThrow();
        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.CANCELADA);
        assertThat(reserva.getMotivoCancelamento()).isEqualTo(MotivoCancelamento.ASSENTO_INDISPONIVEL);
        assertThat(reserva.getStatus()).isEqualTo(StatusReserva.CANCELADA);
        assertThat(redisTemplate.opsForValue().get("assento:trava:" + assentos.get(0))).isNull();
        assertThat(redisTemplate.opsForValue().get("assento:trava:" + assentos.get(1))).isEqualTo(outraCompra);
    }

    @Test
    void assentoIndisponivel_repetidoTentaLiberarTravaNovamente() {
        List<Integer> assentos = List.of(SEQUENCIA.incrementAndGet());
        UUID idCompra = criarCompra(assentos);
        RespostaAssento resposta = resposta(idCompra, assentos, "assento.indisponivel", null);
        respostaAssentoService.processar(resposta);
        redisTemplate.opsForValue().set("assento:trava:" + assentos.get(0), idCompra.toString());

        respostaAssentoService.processar(resposta);

        assertThat(redisTemplate.opsForValue().get("assento:trava:" + assentos.get(0))).isNull();
        assertThat(reservaRepository.findComIngressosById(idCompra).orElseThrow().getEstado())
                .isEqualTo(EstadoReserva.CANCELADA);
    }

    @Test
    void respostaReservada_repetidaNaoAlteraPrimeirosValores() {
        List<Integer> assentos = List.of(SEQUENCIA.incrementAndGet(), SEQUENCIA.incrementAndGet());
        UUID idCompra = criarCompra(assentos);
        respostaAssentoService.processar(resposta(idCompra, assentos, "assento.reservado", List.of(
                new ValorAssento(assentos.get(0), new BigDecimal("250.00")),
                new ValorAssento(assentos.get(1), new BigDecimal("180.00")))));

        respostaAssentoService.processar(resposta(idCompra, assentos, "assento.reservado", List.of(
                new ValorAssento(assentos.get(0), new BigDecimal("300.00")),
                new ValorAssento(assentos.get(1), new BigDecimal("200.00")))));

        var reserva = reservaRepository.findComIngressosById(idCompra).orElseThrow();
        assertThat(reserva.getValorTotal()).isEqualByComparingTo("430.00");
        assertThat(reserva.getIngressos()).extracting(ingresso -> ingresso.getValor())
                .containsExactly(new BigDecimal("250.00"), new BigDecimal("180.00"));
    }

    @Test
    void respostaComAssentosDivergentes_naoAlteraCompra() {
        List<Integer> assentos = List.of(SEQUENCIA.incrementAndGet(), SEQUENCIA.incrementAndGet());
        UUID idCompra = criarCompra(assentos);
        List<Integer> divergentes = List.of(assentos.get(0), SEQUENCIA.incrementAndGet());

        assertThatThrownBy(() -> respostaAssentoService.processar(resposta(idCompra, divergentes,
                "assento.indisponivel", null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> respostaAssentoService.processar(resposta(idCompra,
                List.of(assentos.get(0), assentos.get(0)), "assento.indisponivel", null)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(reservaRepository.findComIngressosById(idCompra).orElseThrow().getEstado())
                .isEqualTo(EstadoReserva.INICIADA);
    }

    @Test
    void respostaDeCompraDesconhecida_naoAlteraOutraCompra() {
        List<Integer> assentos = List.of(SEQUENCIA.incrementAndGet());
        UUID idCompra = criarCompra(assentos);

        respostaAssentoService.processar(resposta(UUID.randomUUID(), assentos, "assento.indisponivel", null));

        assertThat(reservaRepository.findComIngressosById(idCompra).orElseThrow().getEstado())
                .isEqualTo(EstadoReserva.INICIADA);
    }

    @Test
    void respostaComValoresInvalidos_naoAlteraCompra() {
        List<Integer> assentos = List.of(SEQUENCIA.incrementAndGet(), SEQUENCIA.incrementAndGet());
        UUID idCompra = criarCompra(assentos);
        for (BigDecimal invalido : List.of(new BigDecimal("-1.00"), new BigDecimal("1.001"),
                new BigDecimal("100000000.00"))) {
            assertThatThrownBy(() -> respostaAssentoService.processar(resposta(idCompra, assentos,
                    "assento.reservado", List.of(new ValorAssento(assentos.get(0), invalido),
                            new ValorAssento(assentos.get(1), BigDecimal.ONE)))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> respostaAssentoService.processar(resposta(idCompra, assentos,
                "assento.reservado", List.of(new ValorAssento(assentos.get(0), BigDecimal.ONE),
                        new ValorAssento(assentos.get(1), null)))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> respostaAssentoService.processar(resposta(idCompra, assentos,
                "assento.reservado", List.of(new ValorAssento(assentos.get(0), BigDecimal.ONE),
                        new ValorAssento(assentos.get(0), BigDecimal.ONE)))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(reservaRepository.findComIngressosById(idCompra).orElseThrow().getEstado())
                .isEqualTo(EstadoReserva.INICIADA);
    }

    @Test
    void respostaReservada_aposCancelamentoNaoReabreCompra() {
        List<Integer> assentos = List.of(SEQUENCIA.incrementAndGet());
        UUID idCompra = criarCompra(assentos);
        respostaAssentoService.processar(resposta(idCompra, assentos, "assento.indisponivel", null));

        respostaAssentoService.processar(resposta(idCompra, assentos, "assento.reservado", List.of(
                new ValorAssento(assentos.get(0), new BigDecimal("250.00")))));

        var reserva = reservaRepository.findComIngressosById(idCompra).orElseThrow();
        assertThat(reserva.getEstado()).isEqualTo(EstadoReserva.CANCELADA);
        assertThat(reserva.getMotivoCancelamento()).isEqualTo(MotivoCancelamento.ASSENTO_INDISPONIVEL);
        assertThat(reserva.getValorTotal()).isNull();
        var comandos = outboxRepository.findAll().stream()
                .filter(evento -> idCompra.toString().equals(evento.getAgregadoId()))
                .filter(evento -> "assento.liberar".equals(evento.getTipoEvento()))
                .toList();
        assertThat(comandos).hasSize(1);
        assertThat(JsonPath.<String>read(comandos.get(0).getPayload(), "$.idCompra"))
                .isEqualTo(idCompra.toString());
        assertThat(JsonPath.<List<Integer>>read(comandos.get(0).getPayload(), "$.idAssentos"))
                .containsExactlyElementsOf(assentos);
    }

    @Test
    void assentoLiberado_concluiCompensacaoELiberaTrava() {
        List<Integer> assentos = List.of(SEQUENCIA.incrementAndGet());
        UUID idCompra = criarCompra(assentos);
        var reserva = reservaRepository.findComIngressosById(idCompra).orElseThrow();
        reserva.setEstado(EstadoReserva.COMPENSANDO);
        reserva.setMotivoCancelamento(MotivoCancelamento.PRAZO_VENCIDO);
        reservaRepository.saveAndFlush(reserva);

        respostaAssentoService.processar(resposta(idCompra, assentos, "assento.liberado", null));

        var cancelada = reservaRepository.findComIngressosById(idCompra).orElseThrow();
        assertThat(cancelada.getEstado()).isEqualTo(EstadoReserva.CANCELADA);
        assertThat(cancelada.getMotivoCancelamento()).isEqualTo(MotivoCancelamento.PRAZO_VENCIDO);
        assertThat(redisTemplate.opsForValue().get("assento:trava:" + assentos.get(0))).isNull();
    }

    @Test
    void assentoVendido_concluiCompraEProtegeTravaSemDuplicarNotificacao() {
        List<Integer> assentos = List.of(SEQUENCIA.incrementAndGet());
        UUID idCompra = criarCompra(assentos);
        var reserva = reservaRepository.findComIngressosById(idCompra).orElseThrow();
        reserva.setEstado(EstadoReserva.CONFIRMANDO);
        reservaRepository.saveAndFlush(reserva);
        RespostaAssento resposta = resposta(idCompra, assentos, "assento.vendido", null);

        respostaAssentoService.processar(resposta);
        respostaAssentoService.processar(resposta);

        assertThat(reservaRepository.findComIngressosById(idCompra).orElseThrow().getEstado())
                .isEqualTo(EstadoReserva.CONCLUIDA);
        assertThat(redisTemplate.opsForValue().get("assento:trava:" + assentos.get(0)))
                .isEqualTo(idCompra.toString());
        assertThat(redisTemplate.getExpire("assento:trava:" + assentos.get(0))).isEqualTo(-1);
        assertThat(outboxRepository.findAll().stream()
                .filter(evento -> idCompra.toString().equals(evento.getAgregadoId()))
                .filter(evento -> "compra.concluida".equals(evento.getTipoEvento())))
                .hasSize(1);
    }

    private UUID criarCompra(List<Integer> assentos) {
        return reservaService.criarReserva(UUID.randomUUID().toString(), 1, assentos,
                SEQUENCIA.incrementAndGet(), TipoIngresso.INTEIRA).reserva().getId();
    }

    private static RespostaAssento resposta(UUID idCompra, List<Integer> assentos, String tipo,
                                            List<ValorAssento> valores) {
        return new RespostaAssento(UUID.randomUUID(), UUID.randomUUID(), idCompra, assentos, tipo, valores,
                Instant.now());
    }
}
