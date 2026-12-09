package br.engsistemasdistribuidos.pagamento.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record ResolucaoPagamentoRequest(
        @NotNull(message = "O ID da compra é obrigatório") UUID idCompra,
        @NotNull(message = "O número da tentativa é obrigatório")
        @Min(value = 1, message = "A tentativa deve ser maior ou igual a 1") Integer tentativa
) {
}
