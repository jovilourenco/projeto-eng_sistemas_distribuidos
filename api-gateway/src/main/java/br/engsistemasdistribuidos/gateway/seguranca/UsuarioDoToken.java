package br.engsistemasdistribuidos.gateway.seguranca;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Usuário extraído do JWT do Keycloak: o id inteiro vem da claim {@code id_usuario} (atributo do usuário,
 * colocado no token por um mapper do realm), e os papéis vêm de {@code realm_access.roles}.
 */
public record UsuarioDoToken(int id, String perfil, List<String> papeis) {

    public static final String CLAIM_ID = "id_usuario";
    public static final String PAPEL_USUARIO = "USUARIO";
    public static final String PAPEL_GESTOR = "GESTOR_EVENTO";

    /** Lê o usuário do token; um token sem {@code id_usuario} válido é recusado (401). */
    public static UsuarioDoToken de(Jwt jwt) {
        List<String> papeis = papeis(jwt);
        String perfil = papeis.contains(PAPEL_GESTOR) ? PAPEL_GESTOR : PAPEL_USUARIO;
        return new UsuarioDoToken(lerId(jwt.getClaims().get(CLAIM_ID)), perfil, papeis);
    }

    private static int lerId(Object valor) {
        if (valor == null) {
            throw new BadJwtException("Token sem a claim " + CLAIM_ID + ".");
        }
        try {
            int id = Integer.parseInt(valor.toString().trim());
            if (id < 1) {
                throw new NumberFormatException();
            }
            return id;
        } catch (NumberFormatException e) {
            throw new BadJwtException("Claim " + CLAIM_ID + " inválida.");
        }
    }

    private static List<String> papeis(Jwt jwt) {
        Object realmAccess = jwt.getClaims().get("realm_access");
        if (realmAccess instanceof Map<?, ?> mapa && mapa.get("roles") instanceof Collection<?> roles) {
            return roles.stream().map(Object::toString).toList();
        }
        return List.of();
    }
}
