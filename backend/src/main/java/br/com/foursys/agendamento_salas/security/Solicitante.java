package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;

/**
 * Quem está pedindo a operação, identificado pela conta Microsoft.

 * As regras de acesso (sala restrita, duração máxima) olham só o {@code admin}.
 *
 * @param chave identificador estável: {@code tid:oid}

 * @param email e-mail do solicitante
 * @param nome  nome de exibição (pode ser nulo)
 * @param admin {@code true} para o perfil ADMIN
 */
public record Solicitante(String chave, String email, String nome, boolean admin) {

    public static Solicitante de(MicrosoftPrincipal microsoft) {
        return new Solicitante(microsoft.username(), microsoft.email(), microsoft.nome(), microsoft.admin());
    }

    /** Extrai o solicitante da autenticação Microsoft corrente. */

    public static Solicitante de(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated()) {
            if (authentication.getPrincipal() instanceof MicrosoftPrincipal microsoft) {
                return de(microsoft);
            }

        }
        throw new AuthenticationCredentialsNotFoundException("Usuário autenticado não encontrado");
    }

    public PerfilUsuario perfil() {
        return admin ? PerfilUsuario.ADMIN : PerfilUsuario.USER;
    }
}
