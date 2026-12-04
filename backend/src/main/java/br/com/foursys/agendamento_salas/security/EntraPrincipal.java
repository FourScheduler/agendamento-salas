package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.domain.Usuario;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import java.util.Map;

/** Identidade validada pelo provedor; nenhuma senha ou token é enviado ao navegador. */
public class EntraPrincipal extends CustomUserDetails implements OidcUser {
    private final OidcUser delegate;

    public EntraPrincipal(Usuario usuario, OidcUser delegate) {
        super(usuario);
        this.delegate = delegate;
    }

    @Override public String getName() { return getUsername(); }
    @Override public Map<String, Object> getClaims() { return delegate.getClaims(); }
    @Override public Map<String, Object> getAttributes() { return delegate.getAttributes(); }
    @Override public OidcIdToken getIdToken() { return delegate.getIdToken(); }
    @Override public OidcUserInfo getUserInfo() { return delegate.getUserInfo(); }
}
