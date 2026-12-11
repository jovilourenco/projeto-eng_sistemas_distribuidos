package br.engsistemasdistribuidos.reserva.client;

import java.util.UUID;

import org.springframework.stereotype.Component;

import br.engsistemasdistribuidos.reserva.service.PagamentoGateway;

/** Liga o cliente HTTP da issue #51 ao contrato de estados da SAGA da issue #50. */
@Component
public class PagamentoGatewayHttpAdapter implements PagamentoGateway {

    private final PagamentoClient pagamentoClient;

    public PagamentoGatewayHttpAdapter(PagamentoClient pagamentoClient) {
        this.pagamentoClient = pagamentoClient;
    }

    @Override
    public Resultado cobrar(String chaveTentativa, Cobranca cobranca) {
        String chaveEsperada = cobranca.idCompra() + ":" + cobranca.numeroTentativa();
        if (!chaveEsperada.equals(chaveTentativa)) {
            throw new IllegalArgumentException("Chave da tentativa diverge da cobrança");
        }
        return traduzir(pagamentoClient.cobrar(cobranca.idCompra(), cobranca.numeroTentativa(),
                cobranca.valor(), cobranca.metodo(), cobranca.simulacao()));
    }

    @Override
    public Resultado resolver(String chaveTentativa) {
        int separador = chaveTentativa.lastIndexOf(':');
        if (separador < 1) {
            throw new IllegalArgumentException("Chave da tentativa inválida");
        }
        UUID idCompra = UUID.fromString(chaveTentativa.substring(0, separador));
        int tentativa = Integer.parseInt(chaveTentativa.substring(separador + 1));
        if (tentativa < 1) {
            throw new IllegalArgumentException("Número da tentativa inválido");
        }
        return traduzir(pagamentoClient.resolver(idCompra, tentativa));
    }

    private static Resultado traduzir(ResultadoPagamento resultado) {
        if (resultado == null || resultado.status() == null) {
            return Resultado.DESCONHECIDO;
        }
        return switch (resultado.status()) {
            case APROVADO -> Resultado.APROVADO;
            case RECUSADO -> Resultado.RECUSADO;
            case ANULADA -> Resultado.ANULADA;
            case INDISPONIVEL -> Resultado.DESCONHECIDO;
        };
    }
}