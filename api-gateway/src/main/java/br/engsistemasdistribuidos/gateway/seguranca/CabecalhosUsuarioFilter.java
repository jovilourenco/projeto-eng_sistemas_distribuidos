package br.engsistemasdistribuidos.gateway.seguranca;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

import reactor.core.publisher.Mono;

/**
 * Repassa aos serviços o usuário do JWT nos cabeçalhos X-Usuario-Id e X-Usuario-Perfil.
 * Os cabeçalhos enviados pelo cliente são sempre descartados, para ninguém se passar por outro usuário.
 * Com a segurança desligada (perfil de teste do kit), os cabeçalhos do cliente seguem como vieram.
 */
@Component
public class CabecalhosUsuarioFilter implements GlobalFilter, Ordered {

    private final boolean segurancaHabilitada;

    public CabecalhosUsuarioFilter(@Value("${gateway.seguranca.habilitada:true}") boolean segurancaHabilitada) {
        this.segurancaHabilitada = segurancaHabilitada;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!segurancaHabilitada) {
            return chain.filter(exchange);
        }
        return exchange.getPrincipal()
                .filter(JwtAuthenticationToken.class::isInstance)
                .map(principal -> UsuarioDoToken.de(((JwtAuthenticationToken) principal).getToken()))
                .map(usuario -> exchange.mutate().request(req -> req.headers(h -> {
                    h.set(CabecalhosUsuario.ID, String.valueOf(usuario.id()));
                    h.set(CabecalhosUsuario.PERFIL, usuario.perfil());
                })).build())
                .defaultIfEmpty(semCabecalhos(exchange))
                .flatMap(chain::filter);
    }

    private static ServerWebExchange semCabecalhos(ServerWebExchange exchange) {
        return exchange.mutate().request(req -> req.headers(h -> {
            h.remove(CabecalhosUsuario.ID);
            h.remove(CabecalhosUsuario.PERFIL);
        })).build();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
