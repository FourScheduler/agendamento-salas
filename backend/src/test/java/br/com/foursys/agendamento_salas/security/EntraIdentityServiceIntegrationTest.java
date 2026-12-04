package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.domain.Usuario;
import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import br.com.foursys.agendamento_salas.infrastructure.persistence.repository.UsuarioJpaRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;

@Transactional
class EntraIdentityServiceIntegrationTest extends EntraTestSupport {
    @Autowired EntraIdentityService identity;
    @Autowired UsuarioJpaRepository repository;

    static Stream<Arguments> roles() {
        return Stream.of(
                Arguments.of(List.of("ADMIN"), PerfilUsuario.ADMIN),
                Arguments.of(List.of("USER", "ADMIN"), PerfilUsuario.ADMIN),
                Arguments.of(List.of("admin"), PerfilUsuario.USER),
                Arguments.of(List.of("ROLE_ADMIN"), PerfilUsuario.USER),
                Arguments.of(List.of(" ADMIN "), PerfilUsuario.USER),
                Arguments.of("ADMIN", PerfilUsuario.USER),
                Arguments.of(List.of("OTHER"), PerfilUsuario.USER),
                Arguments.of(null, PerfilUsuario.USER));
    }

    @ParameterizedTest @MethodSource("roles")
    void somenteArrayContendoRoleExataAdminPromove(Object roles, PerfilUsuario expected) {
        var claims = claims();
        if (roles != null) claims.put("roles", roles);
        claims.put("groups", List.of("ADMIN"));
        var principal = identity.authenticate(oidc(claims));
        assertThat(principal.getAuthorities()).extracting("authority").containsExactly("ROLE_" + expected);
        assertThat(repository.findById(principal.getId()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.USER);
    }

    static Stream<Arguments> invalidClaims() {
        return Stream.of(Arguments.of("tid", null), Arguments.of("oid", null),
                Arguments.of("tid", "invalido"), Arguments.of("oid", "invalido"),
                Arguments.of("tid", "99999999-9999-4999-8999-999999999999"),
                Arguments.of("acct", 1), Arguments.of("acct", "1"), Arguments.of("acct", null));
    }

    @ParameterizedTest @MethodSource("invalidClaims")
    void rejeitaIdentidadeInelegivelSemProvisionar(String key, Object value) {
        var claims = claims();
        claims.put("roles", List.of("ADMIN"));
        if (value == null) claims.remove(key); else claims.put(key, value);
        long before = repository.count();
        assertThatThrownBy(() -> identity.authenticate(oidc(claims))).isInstanceOf(OAuth2AuthenticationException.class);
        assertThat(repository.count()).isEqualTo(before);
    }

    @Test
    void jitReutilizaParTidOidMesmoComMudancaEmailENaoUneContaLocalOuOutroOid() {
        String email = UUID.randomUUID() + "@example.invalid";
        var local = repository.saveAndFlush(Usuario.builder().email(email).nome("Local")
                .password("hash-local").perfilUsuario(PerfilUsuario.ADMIN).build());
        long before = repository.count();
        var claims = claims();
        claims.put("email", email);
        claims.put("preferred_username", email);
        var first = identity.authenticate(oidc(claims));
        claims.put("email", "alterado@example.invalid");
        claims.put("preferred_username", "alterado@example.invalid");
        var repeated = identity.authenticate(oidc(claims));
        assertThat(repeated.getId()).isEqualTo(first.getId()).isNotEqualTo(local.getId());
        claims.put("oid", UUID.randomUUID().toString());
        claims.put("email", email);
        var other = identity.authenticate(oidc(claims));
        assertThat(other.getId()).isNotEqualTo(first.getId()).isNotEqualTo(local.getId());
        assertThat(repository.count()).isEqualTo(before + 2);
        var stored = repository.findById(first.getId()).orElseThrow();
        assertThat(stored.getTenantId()).isEqualTo(TENANT);
        assertThat(stored.getObjectId()).isNotBlank();
        assertThat(stored.getEmail()).isNotEqualTo(email);
        assertThat(stored.getPassword()).isEqualTo("!ENTRA_ONLY");
        assertThat(local.getPerfilUsuario()).isEqualTo(PerfilUsuario.ADMIN);
    }

    @Test
    void usaIdTokenNaoClaimsOuAuthoritiesSubstituidosPeloUserInfo() {
        var claims = claims();
        var token = oidc(claims).getIdToken();
        var info = new OidcUserInfo(Map.of("sub", claims.get("sub"), "tid", "tenant-alheio",
                "oid", "outro-oid", "roles", List.of("ADMIN")));
        var delegate = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_ADMIN")), token, info);
        var principal = identity.authenticate(delegate);
        assertThat(principal.getAuthorities()).extracting("authority").containsExactly("ROLE_USER");
        assertThat(principal.getIdToken()).isSameAs(token);
        assertThat(principal.getUserInfo()).isSameAs(info);
        assertThat(principal.getClaims()).isEqualTo(delegate.getClaims());
        assertThat(principal.getAttributes()).isEqualTo(delegate.getAttributes());
        assertThat(principal.getName()).isEqualTo(principal.getUsername());
        assertThat(principal.getPassword()).isNull();
        assertThat(repository.findById(principal.getId()).orElseThrow().getObjectId()).isEqualTo(claims.get("oid"));
    }

    @Test
    void novasRolesNaoAlteramPrincipalDeSessaoAnteriorNemPerfilPersistido() {
        var claims = claims();
        claims.put("roles", List.of("ADMIN"));
        var admin = identity.authenticate(oidc(claims));
        claims.remove("roles");
        var user = identity.authenticate(oidc(claims));
        assertThat(user.getId()).isEqualTo(admin.getId());
        assertThat(admin.getAuthorities()).extracting("authority").containsExactly("ROLE_ADMIN");
        assertThat(user.getAuthorities()).extracting("authority").containsExactly("ROLE_USER");
        assertThat(repository.findById(user.getId()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.USER);
    }
}
