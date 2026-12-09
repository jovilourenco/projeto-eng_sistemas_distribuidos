package br.engsistemasdistribuidos.reserva.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import br.engsistemasdistribuidos.reserva.model.EstadoReserva;
import br.engsistemasdistribuidos.reserva.model.Reserva;

public interface ReservaRepository extends JpaRepository<Reserva, UUID> {

    // A reserva quase sempre é usada com os ingressos: carregá-los na mesma consulta evita uma segunda ida ao banco.
    @EntityGraph(attributePaths = "ingressos")
    Optional<Reserva> findComIngressosById(UUID id);

    List<Reserva> findByEstadoIn(List<EstadoReserva> estados);

    List<Reserva> findByEstadoAndDataTentativaLessThanEqual(EstadoReserva estado,
                                                             LocalDateTime dataTentativa);

    // Compras nos estados informados cujo prazo de pagamento já venceu, as mais antigas primeiro (no máximo 100).
    List<Reserva> findTop100ByEstadoInAndDataExpiracaoLessThanEqualOrderByDataExpiracaoAsc(
            Collection<EstadoReserva> estados, LocalDateTime limite);
}
