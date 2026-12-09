package br.engsistemasdistribuidos.reserva.model;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(schema = "reserva", name = "chave_pagamento",
        uniqueConstraints = @UniqueConstraint(columnNames = {"id_reserva", "chave"}))
public class ChavePagamento {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "id_reserva", nullable = false)
    private UUID idReserva;

    @Column(name = "chave", nullable = false)
    private String chave;

    @Column(name = "hash_requisicao", nullable = false)
    private String hashRequisicao;

    protected ChavePagamento() { }

    public ChavePagamento(UUID idReserva, String chave, String hashRequisicao) {
        this.idReserva = idReserva;
        this.chave = chave;
        this.hashRequisicao = hashRequisicao;
    }

    public String getHashRequisicao() {
        return hashRequisicao;
    }
}
