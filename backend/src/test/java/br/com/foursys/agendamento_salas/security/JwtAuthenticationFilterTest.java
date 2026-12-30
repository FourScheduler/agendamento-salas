package br.com.foursys.agendamento_salas.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JwtAuthenticationFilterTest {
    private final JwtService jwtService = mock(JwtService.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService);

    @AfterEach
    void limpar() { SecurityContextHolder.clearContext(); }

    @Test
    void semBearerContinuaSemAutenticar() throws Exception {
        var request = request();
        request.addHeader("Authorization", "Basic abc");
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertSame(request, chain.getRequest());
        verifyNoInteractions(jwtService);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void tokenMicrosoftValidoAutenticaSemConsultarUsuarioLocal() throws Exception {
        var request = request();
        request.addHeader("Authorization", "Bearer token-valido");
        var principal = new MicrosoftPrincipal("tenant", "objeto", "ana@example.com", "Ana", false);
        when(jwtService.extractMicrosoftPrincipal("token-valido")).thenReturn(principal);
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertSame(principal, SecurityContextHolder.getContext().getAuthentication().getPrincipal());
        assertEquals("ROLE_USER", SecurityContextHolder.getContext().getAuthentication().getAuthorities().iterator().next().getAuthority());
        assertSame(request, chain.getRequest());
    }

    @Test
    void tokenSemIdentidadeMicrosoftNaoAutentica() throws Exception {
        var request = request();
        request.addHeader("Authorization", "Bearer token-invalido");
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertSame(request, chain.getRequest());
    }

    @Test
    void preservaAutenticacaoExistente() throws Exception {
        var request = request();
        request.addHeader("Authorization", "Bearer novo-token");
        var existing = new UsernamePasswordAuthenticationToken("existente", null, java.util.List.of());
        SecurityContextHolder.getContext().setAuthentication(existing);
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertSame(existing, SecurityContextHolder.getContext().getAuthentication());
        assertSame(request, chain.getRequest());
    }

    private MockHttpServletRequest request() {
        var request = new MockHttpServletRequest();
        request.setMethod("GET");
        request.setRequestURI("/api/test");
        return request;
    }
}
