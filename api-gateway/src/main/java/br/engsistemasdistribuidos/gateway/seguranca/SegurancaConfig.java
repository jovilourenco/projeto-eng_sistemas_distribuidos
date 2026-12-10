package br.engsistemasdistribuidos.gateway.seguranca;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.server.SecurityWebFilterChain;

import reactor.core.publisher.Mono;

/**
 * Autenticação no gateway: sem token, 401; com token válido mas sem o papel exigido, 403.
 * Com {@code gateway.seguranca.habilitada=false} (perfil de teste do kit), tudo é liberado.
 */
@Configuration
@EnableWebFluxSecurity
public class SegurancaConfig {

    private static final String USUARIO = UsuarioDoToken.PAPEL_USUARIO;
    private static final String GESTOR = UsuarioDoToken.PAPEL_GESTOR;

    @Bean
    @ConditionalOnProperty(name = "gateway.seguranca.habilitada", havingValue = "true", matchIfMissing = true)
    SecurityWebFilterChain comAutenticacao(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(rotas -> rotas
                        .pathMatchers("/actuator/health").permitAll()
                        // Consultar eventos e assentos: qualquer usuário; criar, alterar e excluir: só o gestor
                        .pathMatchers(HttpMethod.GET, "/eventos/**").hasAnyRole(USUARIO, GESTOR)
                        .pathMatchers("/eventos/**").hasRole(GESTOR)
                        // Reservas e ingressos: qualquer usuário (os serviços conferem o dono)
                        .pathMatchers("/reservas/**", "/ingressos/**").hasAnyRole(USUARIO, GESTOR)
                        .anyExchange().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(SegurancaConfig::converter)))
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = "gateway.seguranca.habilitada", havingValue = "false")
    SecurityWebFilterChain semAutenticacao(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(rotas -> rotas.anyExchange().permitAll())
                .build();
    }

    // Papéis do realm viram ROLE_*; o nome do principal é o id_usuario (usado pelo rate limit)
    private static Mono<AbstractAuthenticationToken> converter(Jwt jwt) {
        UsuarioDoToken usuario = UsuarioDoToken.de(jwt);
        var autoridades = usuario.papeis().stream()
                .map(papel -> new SimpleGrantedAuthority("ROLE_" + papel))
                .toList();
        return Mono.just(new JwtAuthenticationToken(jwt, autoridades, String.valueOf(usuario.id())));
    }
}
