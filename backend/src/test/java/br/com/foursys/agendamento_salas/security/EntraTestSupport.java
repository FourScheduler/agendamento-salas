package br.com.foursys.agendamento_salas.security;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("test")
@SpringBootTest(properties = {
        "app.auth.mode=entra",
        "app.entra.tenant-id=11111111-1111-4111-8111-111111111111",
        "app.entra.client-id=22222222-2222-4222-8222-222222222222",
        "app.entra.client-secret=fake",
        "app.entra.redirect-uri=http://localhost/login/oauth2/code/entra",
        "app.auth.frontend-url=http://localhost:4200",
        "spring.config.import=",
        "spring.datasource.url=jdbc:h2:mem:entra202;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "ollama.warmup.enabled=false"
})
public abstract class EntraTestSupport {
    protected static final String TENANT = "11111111-1111-4111-8111-111111111111";
    protected static final String CLIENT = "22222222-2222-4222-8222-222222222222";

    protected Map<String, Object> claims() {
        Map<String, Object> claims = new HashMap<>();
        claims.put("sub", "subject-ficticio");
        claims.put("tid", TENANT);
        claims.put("oid", UUID.randomUUID().toString());
        claims.put("acct", 0);
        claims.put("name", "Pessoa Ficticia");
        claims.put("email", "pessoa@example.invalid");
        claims.put("preferred_username", "pessoa@example.invalid");
        return claims;
    }

    /** Claims de um token supostamente já validado pelo framework; não testa assinatura/issuer/nonce. */
    protected OidcUser oidc(Map<String, Object> claims) {
        Instant now = Instant.now();
        return new DefaultOidcUser(List.of(),
                new OidcIdToken("fixture-nao-e-jwt-assinado", now.minusSeconds(60), now.plusSeconds(3600), claims));
    }

    protected OAuth2AuthenticationToken authentication(EntraPrincipal principal) {
        return new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "entra");
    }

    protected void setAuthentication(EntraPrincipal principal) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication(principal));
        SecurityContextHolder.setContext(context);
    }

    protected MockHttpSession session(EntraPrincipal principal) {
        var session = new MockHttpSession();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication(principal));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        session.setAttribute(EntraSessionFilter.DEADLINE, Instant.now().plusSeconds(600));
        return session;
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }
}
