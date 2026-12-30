package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;

/**
 * Quem está pedindo a operação, independente de existir um {@code Usuario} no banco.
 * As regras de acesso (sala restrita, duração máxima) olham só o {@code admin}.
 *
 * @param chave identificador estável: {@code tid:oid} para o login Microsoft, {@code local:<id>} para o legado
 * @param email e-mail do solicitante
 * @param nome  nome de exibição (pode ser nulo)
 * @param admin {@code true} para o perfil ADMIN
 */
public record Solicitante(String chave, String email, String nome, boolean admin) {

    public static Solicitante de(MicrosoftPrincipal microsoft) {
        return new Solicitante(microsoft.username(), microsoft.email(), microsoft.nome(), microsoft.admin());
    }

    public static Solicitante de(CustomUserDetails local) {
        return new Solicitante("local:" + local.getId(), local.getUsername(), local.getNome(),
                local.getPerfil() == PerfilUsuario.ADMIN);
    }

    /** Extrai o solicitante da autenticação corrente (login Microsoft ou usuário local). */
    public static Solicitante de(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated()) {
            if (authentication.getPrincipal() instanceof MicrosoftPrincipal microsoft) {
                return de(microsoft);
            }
            if (authentication.getPrincipal() instanceof CustomUserDetails local) {
                return de(local);
            }
        }
        throw new AuthenticationCredentialsNotFoundException("Usuário autenticado não encontrado");
    }

    public PerfilUsuario perfil() {
        return admin ? PerfilUsuario.ADMIN : PerfilUsuario.USER;
    }
}
