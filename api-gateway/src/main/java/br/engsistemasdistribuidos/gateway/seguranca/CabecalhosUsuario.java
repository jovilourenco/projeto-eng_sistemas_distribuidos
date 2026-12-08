package br.engsistemasdistribuidos.gateway.seguranca;

/** Cabeçalhos com o usuário autenticado, lidos pelos serviços (ADR-006). */
public final class CabecalhosUsuario {

    public static final String ID = "X-Usuario-Id";
    public static final String PERFIL = "X-Usuario-Perfil";

    private CabecalhosUsuario() {
    }
}
