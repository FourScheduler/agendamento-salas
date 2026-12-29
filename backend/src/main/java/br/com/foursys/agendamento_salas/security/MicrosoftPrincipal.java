package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

/** Identidade validada pelo Entra; não representa um Usuario persistido. */
public record MicrosoftPrincipal(String tenantId, String objectId, String email, String nome, boolean admin) {
    public String username() {
        return tenantId + ":" + objectId;
    }

    public PerfilUsuario perfil() {
        return admin ? PerfilUsuario.ADMIN : PerfilUsuario.USER;
    }

    public List<SimpleGrantedAuthority> authorities() {
        return List.of(new SimpleGrantedAuthority(admin ? "ROLE_ADMIN" : "ROLE_USER"));
    }
}
