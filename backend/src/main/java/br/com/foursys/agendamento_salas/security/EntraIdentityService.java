package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.domain.Usuario;
import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import br.com.foursys.agendamento_salas.infrastructure.persistence.repository.UsuarioJpaRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.UUID;

@Service
@ConditionalOnProperty(name = "app.auth.mode", havingValue = "entra")
public class EntraIdentityService {
    private final UsuarioJpaRepository repository;
    private final String tenant;

    public EntraIdentityService(UsuarioJpaRepository repository, @Value("${app.entra.tenant-id}") String tenant) {
        this.repository = repository;
        this.tenant = UUID.fromString(tenant).toString();
    }

    @Transactional
    public EntraPrincipal authenticate(OidcUser user) {
        // Ler exclusivamente o ID token validado, não atributos substituídos pelo UserInfo.
        var claims = user.getIdToken().getClaims();
        String tid = uuid(claims.get("tid"));
        String oid = uuid(claims.get("oid"));
        if (!tenant.equals(tid) || !"0".equals(String.valueOf(claims.get("acct")))) {
            throw new OAuth2AuthenticationException("unauthorized_tenant_or_guest");
        }
        Object roles = claims.get("roles");
        boolean admin = roles instanceof List<?> list && list.contains("ADMIN");
        Usuario stored = repository.findByTenantIdAndObjectId(tid, oid).orElseGet(() -> {
            Usuario novo = new Usuario();
            novo.setTenantId(tid);
            novo.setObjectId(oid);
            // Chave técnica: não mesclar com contas locais ou outra identidade pelo e-mail.
            novo.setEmail(oid + "@" + tid + ".invalid");
            novo.setNome(String.valueOf(claims.getOrDefault("name", "Funcionário")));
            novo.setPassword("!ENTRA_ONLY");
            novo.setPerfilUsuario(PerfilUsuario.USER);
            return repository.saveAndFlush(novo);
        });
        // O papel pertence à sessão, nunca à linha compartilhada entre sessões antigas/novas.
        Usuario principal = Usuario.builder().id(stored.getId()).email(stored.getEmail())
                .nome(stored.getNome()).tenantId(tid).objectId(oid)
                .perfilUsuario(admin ? PerfilUsuario.ADMIN : PerfilUsuario.USER).build();
        return new EntraPrincipal(principal, user);
    }

    private String uuid(Object value) {
        try { return UUID.fromString(String.valueOf(value)).toString(); }
        catch (IllegalArgumentException ex) { throw new OAuth2AuthenticationException("invalid_identity_claim"); }
    }
}
