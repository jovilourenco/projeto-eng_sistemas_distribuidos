package br.engsistemasdistribuidos.pagamento.controller;

import br.engsistemasdistribuidos.pagamento.dto.request.PagamentoRequest;
import br.engsistemasdistribuidos.pagamento.dto.request.ResolucaoPagamentoRequest;
import br.engsistemasdistribuidos.pagamento.dto.response.PagamentoResponse;
import br.engsistemasdistribuidos.pagamento.mapper.PagamentoMapper;
import br.engsistemasdistribuidos.pagamento.model.Pagamento;
import br.engsistemasdistribuidos.pagamento.service.PagamentoService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/pagamentos")
public class PagamentoController {

    private final PagamentoService pagamentoService;
    private final PagamentoMapper pagamentoMapper;

    public PagamentoController(PagamentoService pagamentoService, PagamentoMapper pagamentoMapper) {
        this.pagamentoService = pagamentoService;
        this.pagamentoMapper = pagamentoMapper;
    }

    @PostMapping
    public ResponseEntity<PagamentoResponse> criarPagamento(@Valid @RequestBody PagamentoRequest request) {
        Pagamento pagamento = pagamentoService.processarPagamento(
                request.idCompra(),
                request.tentativa(),
                request.valor(),
                request.metodo(),
                request.simulacao()
        );

        PagamentoResponse response = pagamentoMapper.toResponse(pagamento);
        // Uma cobrança que chegou após a resolução recebe o estado ANULADA já gravado.
        // O 409 distingue esse caso de uma recusa de pagamento (402) para o orquestrador.
        HttpStatus statusHttp = switch (pagamento.getStatus()) {
            case "APROVADO" -> HttpStatus.OK;
            case "RECUSADO" -> HttpStatus.PAYMENT_REQUIRED;
            case "ANULADA" -> HttpStatus.CONFLICT;
            default -> throw new IllegalStateException("Estado de pagamento desconhecido: " + pagamento.getStatus());
        };

        return ResponseEntity.status(statusHttp).body(response);
    }

    @PostMapping("/resolver")
    public ResponseEntity<PagamentoResponse> resolverPagamento(
            @Valid @RequestBody ResolucaoPagamentoRequest request) {
        Pagamento pagamento = pagamentoService.resolverPagamento(request.idCompra(), request.tentativa());
        return ResponseEntity.ok(pagamentoMapper.toResponse(pagamento));
    }
}
