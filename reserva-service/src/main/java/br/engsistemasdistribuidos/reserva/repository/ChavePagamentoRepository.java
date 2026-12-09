package br.engsistemasdistribuidos.reserva.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import br.engsistemasdistribuidos.reserva.model.ChavePagamento;

public interface ChavePagamentoRepository extends JpaRepository<ChavePagamento, UUID> {

    Optional<ChavePagamento> findByIdReservaAndChave(UUID idReserva, String chave);

    void deleteByIdReservaAndChave(UUID idReserva, String chave);
}
