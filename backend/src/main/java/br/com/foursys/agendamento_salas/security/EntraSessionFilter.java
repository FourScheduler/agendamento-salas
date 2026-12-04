package br.com.foursys.agendamento_salas.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.time.Instant;

/** Limite absoluto independente de atividade; não renova tokens silenciosamente. */
public class EntraSessionFilter extends OncePerRequestFilter {
    public static final String DEADLINE = "entra.session.deadline";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var session = request.getSession(false);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof EntraPrincipal) {
            Object deadline = session == null ? null : session.getAttribute(DEADLINE);
            if (!(deadline instanceof Instant instant) || !Instant.now().isBefore(instant)) {
                if (session != null) session.invalidate();
                SecurityContextHolder.clearContext();
            }
        }
        chain.doFilter(request, response);
    }
}
