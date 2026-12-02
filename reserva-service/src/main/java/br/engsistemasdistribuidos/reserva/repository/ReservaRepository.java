package br.engsistemasdistribuidos.reserva.repository;

import java.util.Optional;
import java.util.List;
import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import br.engsistemasdistribuidos.reserva.model.Reserva;
import br.engsistemasdistribuidos.reserva.model.EstadoReserva;

public interface ReservaRepository extends JpaRepository<Reserva, UUID> {

    // A reserva quase sempre é usada com os ingressos: carregá-los na mesma consulta evita uma segunda ida ao banco.
    @EntityGraph(attributePaths = "ingressos")
    Optional<Reserva> findComIngressosById(UUID id);

    List<Reserva> findByEstadoInAndDataExpiracaoLessThanEqual(List<EstadoReserva> estados,
                                                               LocalDateTime dataExpiracao);

    List<Reserva> findByEstadoIn(List<EstadoReserva> estados);

    List<Reserva> findByEstadoAndDataTentativaLessThanEqual(EstadoReserva estado,
                                                             LocalDateTime dataTentativa);
}
