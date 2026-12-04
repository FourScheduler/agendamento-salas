package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.domain.Usuario;
import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import jakarta.servlet.FilterChain;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class EntraSessionFilterTest {
    private void authenticate() {
        var token = new OidcIdToken("fixture-nao-assinada", Instant.EPOCH, Instant.now().plusSeconds(3600),
                Map.of("sub", "ficticio"));
        var principal = new EntraPrincipal(Usuario.builder().id(999L).email("ficticio@example.invalid")
                .perfilUsuario(PerfilUsuario.USER).build(), new DefaultOidcUser(List.of(), token));
        SecurityContextHolder.getContext().setAuthentication(
                new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "entra"));
    }

    @AfterEach
    void clear() { SecurityContextHolder.clearContext(); }

    @ParameterizedTest @NullSource @ValueSource(strings = {"expired", "invalid"})
    void invalidaSessaoELimpaContextoParaDeadlineAusenteExpiradoOuInvalido(String kind) throws Exception {
        authenticate();
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var session = new MockHttpSession();
        request.setSession(session);
        if (kind != null) session.setAttribute(EntraSessionFilter.DEADLINE,
                kind.equals("expired") ? Instant.EPOCH : "deadline-invalido");
        var chain = mock(FilterChain.class);
        new EntraSessionFilter().doFilter(request, response, chain);
        assertThat(session.isInvalid()).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }

    @Test
    void principalEntraSemSessaoPerdeAutenticacaoENaoCriaSessao() throws Exception {
        authenticate();
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);
        new EntraSessionFilter().doFilter(request, response, chain);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getSession(false)).isNull();
        verify(chain).doFilter(request, response);
    }

    @Test
    void deadlineFuturoPreservaAutenticacaoESemRenovacao() throws Exception {
        authenticate();
        var auth = SecurityContextHolder.getContext().getAuthentication();
        var request = new MockHttpServletRequest();
        var session = new MockHttpSession();
        Instant deadline = Instant.now().plusSeconds(600);
        session.setAttribute(EntraSessionFilter.DEADLINE, deadline);
        request.setSession(session);
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);
        new EntraSessionFilter().doFilter(request, response, chain);
        assertThat(session.isInvalid()).isFalse();
        assertThat(session.getAttribute(EntraSessionFilter.DEADLINE)).isEqualTo(deadline);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(auth);
        verify(chain).doFilter(request, response);
    }

    @Test
    void requisicaoAnonimaNaoCriaSessao() throws Exception {
        var request = new MockHttpServletRequest();
        new EntraSessionFilter().doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));
        assertThat(request.getSession(false)).isNull();
    }
}
