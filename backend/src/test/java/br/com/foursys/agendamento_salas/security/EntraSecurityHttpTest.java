package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.controller.AuthController;
import br.com.foursys.agendamento_salas.infrastructure.persistence.repository.UsuarioJpaRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@Transactional
class EntraSecurityHttpTest extends EntraTestSupport {
    @Autowired MockMvc mvc;
    @Autowired EntraIdentityService identity;
    @Autowired UsuarioJpaRepository repository;
    @Autowired JwtService jwtService;
    @Autowired ClientRegistrationRepository registrations;
    @Autowired ApplicationContext context;

    private EntraPrincipal principal(boolean admin) {
        var claims = claims();
        if (admin) claims.put("roles", List.of("ADMIN"));
        return identity.authenticate(oidc(claims));
    }

    @Test
    void configuracaoPublicaERegistroOidcSemDiscoveryOuRede() throws Exception {
        mvc.perform(get("/auth/config")).andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("entra"));
        assertThat(context.getBeansOfType(AuthController.class)).isEmpty();
        var registration = registrations.findByRegistrationId("entra");
        assertThat(registration.getClientId()).isEqualTo(CLIENT);
        assertThat(registration.getRedirectUri()).isEqualTo("http://localhost/login/oauth2/code/entra");
        assertThat(registration.getScopes()).containsExactlyInAnyOrder("openid", "profile", "email");
        assertThat(registration.getProviderDetails().getIssuerUri())
                .isEqualTo("https://login.microsoftonline.com/" + TENANT + "/v2.0");
        assertThat(registration.getProviderDetails().getJwkSetUri())
                .isEqualTo("https://login.microsoftonline.com/" + TENANT + "/discovery/v2.0/keys");
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void meUsaPerfilDaSessaoOidcENaoPerfilPersistido(boolean admin) throws Exception {
        var principal = principal(admin);
        mvc.perform(get("/api/usuarios/me").session(session(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(principal.getId().intValue()))
                .andExpect(jsonPath("$.perfilUsuario").value(admin ? "ADMIN" : "USER"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.idToken").doesNotExist())
                .andExpect(jsonPath("$.clientSecret").doesNotExist());
        assertThat(repository.findById(principal.getId()).orElseThrow().getPerfilUsuario().name()).isEqualTo("USER");
    }

    @Test
    void listarUsuariosExigeAdmin() throws Exception {
        mvc.perform(get("/api/usuarios").session(session(principal(false)))).andExpect(status().isForbidden());
        mvc.perform(get("/api/usuarios").session(session(principal(true)))).andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    void semSessaoOuApenasBearerLocalValidoNaoAutentica() throws Exception {
        mvc.perform(get("/api/usuarios/me")).andExpect(status().isUnauthorized());
        var principal = principal(true);
        String legacy = jwtService.generateToken(principal);
        assertThat(jwtService.isTokenValid(legacy, principal)).isTrue();
        mvc.perform(get("/api/usuarios/me").header("Authorization", "Bearer " + legacy))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginLocalECadastroContinuamBloqueadosComSessaoAdminECsrfValido() throws Exception {
        var session = session(principal(true));
        mvc.perform(post("/auth/login").session(session).with(csrf()).contentType("application/json")
                        .content("{\"email\":\"pessoa@example.invalid\",\"password\":\"fake\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/usuarios").session(session).with(csrf()).contentType("application/json")
                        .content("{\"nome\":\"Pessoa\",\"email\":\"nova@example.invalid\",\"password\":\"fake\",\"perfilUsuario\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void csrfPublicoRetornaTokenEHeaderConfigurados() throws Exception {
        var result = mvc.perform(get("/auth/csrf")).andExpect(status().isOk())
                .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"))
                .andExpect(jsonPath("$.token").isNotEmpty()).andReturn();
        assertThat(result.getRequest().getSession(false)).isNotNull();
    }

    @Test
    void logoutRejeitaCsrfAusenteOuIncorretoEPreservaSessao() throws Exception {
        var session = session(principal(true));
        mvc.perform(post("/auth/logout").session(session)).andExpect(status().isForbidden());
        mvc.perform(post("/auth/logout").session(session).header("X-XSRF-TOKEN", "incorreto"))
                .andExpect(status().isForbidden());
        assertThat(session.isInvalid()).isFalse();
        mvc.perform(get("/api/usuarios/me").session(session)).andExpect(status().isOk());
        mvc.perform(get("/auth/logout").session(session)).andExpect(status().isNotFound());
        assertThat(session.isInvalid()).isFalse();
    }

    @Test
    void logoutComTokenObtidoDoEndpointInvalidaSessao() throws Exception {
        var session = session(principal(false));
        var result = mvc.perform(get("/auth/csrf").session(session)).andExpect(status().isOk()).andReturn();
        var token = (CsrfToken) result.getRequest().getAttribute(CsrfToken.class.getName());
        mvc.perform(post("/auth/logout").session(session).header(token.getHeaderName(), token.getToken()))
                .andExpect(status().isNoContent()).andExpect(cookie().maxAge("JSESSIONID", 0));
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/api/usuarios/me").cookie(new jakarta.servlet.http.Cookie("JSESSIONID", session.getId())))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest @NullSource @ValueSource(strings = {"expired", "invalid"})
    void deadlineAusenteExpiradoOuTipoInvalidoRecusaEInvalidaSessao(String kind) throws Exception {
        MockHttpSession session = session(principal(true));
        if (kind == null) session.removeAttribute(EntraSessionFilter.DEADLINE);
        else session.setAttribute(EntraSessionFilter.DEADLINE,
                kind.equals("expired") ? Instant.EPOCH : "2099-01-01T00:00:00Z");
        mvc.perform(get("/api/usuarios/me").session(session)).andExpect(status().isUnauthorized());
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void atividadeNaoRenovaDeadlineAbsoluto() throws Exception {
        var session = session(principal(false));
        Object deadline = session.getAttribute(EntraSessionFilter.DEADLINE);
        mvc.perform(get("/api/usuarios/me").session(session)).andExpect(status().isOk());
        mvc.perform(get("/api/usuarios/me").session(session)).andExpect(status().isOk());
        assertThat(session.getAttribute(EntraSessionFilter.DEADLINE)).isEqualTo(deadline);
    }
}
