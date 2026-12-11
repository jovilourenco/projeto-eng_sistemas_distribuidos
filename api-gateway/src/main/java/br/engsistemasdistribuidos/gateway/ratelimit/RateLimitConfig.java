package br.engsistemasdistribuidos.gateway.ratelimit;

import java.net.InetSocketAddress;
import java.util.Optional;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import br.engsistemasdistribuidos.gateway.seguranca.CabecalhosUsuario;
import reactor.core.publisher.Mono;

/**
 * Chave do rate limit: o usuário do token (nome do principal = id_usuario). Sem token (segurança desligada),
 * o cabeçalho X-Usuario-Id enviado pelo kit; sem ele, o IP do cliente.
 */
@Configuration
public class RateLimitConfig {

    @Bean
    KeyResolver usuarioKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(principal -> "usuario:" + principal.getName())
                .switchIfEmpty(Mono.fromSupplier(() -> {
                    String id = exchange.getRequest().getHeaders().getFirst(CabecalhosUsuario.ID);
                    if (id != null && !id.isBlank()) {
                        return "usuario:" + id.trim();
                    }
                    return "ip:" + Optional.ofNullable(exchange.getRequest().getRemoteAddress())
                            .map(InetSocketAddress::getAddress)
                            .map(Object::toString)
                            .orElse("desconhecido");
                }));
    }
}
