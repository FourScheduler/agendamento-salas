package br.com.foursys.agendamento_salas.security;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class SecurityUtils {

    /**
     * Usuário local (login por e-mail e senha), com o id do banco. Falha para o login Microsoft, que
     * não tem {@code Usuario} persistido: nesse caso use {@link #solicitante()}.
     */
    public AuthenticatedUser get() {
        var authentication =
                SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof CustomUserDetails principal)) {
            throw new AuthenticationCredentialsNotFoundException(
                    "Usuário autenticado não encontrado"
            );
        }

        return new AuthenticatedUser(principal.getId(), principal.getUsername());
    }

    /** Identidade do usuário logado, seja ele Microsoft ou local. */
    public Solicitante solicitante() {
        return Solicitante.de(SecurityContextHolder.getContext().getAuthentication());
    }
}
