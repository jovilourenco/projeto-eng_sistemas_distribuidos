package br.engsistemasdistribuidos.reserva.repository;

import br.engsistemasdistribuidos.reserva.model.OutboxEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;
import java.util.Optional;

@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    // Eventos não processados, do antigo para o mais novo.
    List<OutboxEvent> findByProcessadoFalseOrderByDataCriacaoAsc();

    Optional<OutboxEvent> findFirstByAgregadoIdAndTipoEventoOrderByDataCriacaoDesc(String agregadoId,
                                                                                   String tipoEvento);
    // Mesma consulta, limitada a um lote (o relay publica no máximo um lote por ciclo).
    List<OutboxEvent> findByProcessadoFalseOrderByDataCriacaoAsc(Pageable pagina);
}
