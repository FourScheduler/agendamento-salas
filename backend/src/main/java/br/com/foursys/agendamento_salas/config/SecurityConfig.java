package br.com.foursys.agendamento_salas.config;

import br.com.foursys.agendamento_salas.controller.MicrosoftSsoController;
import br.com.foursys.agendamento_salas.security.JwtAuthenticationFilter;
import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.AuthorizationDecision;

import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;




import java.time.LocalDateTime;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final CorsConfigurationSource corsConfigurationSource;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            CorsConfigurationSource corsConfigurationSource
    ) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.corsConfigurationSource = corsConfigurationSource;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(
            AuthenticationConfiguration configuration
    ) throws Exception {
        return configuration.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http
    ) throws Exception {

        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/auth/login").permitAll()
                        // Login Microsoft: com o SSO desligado, o controller responde "indisponível".
                        .requestMatchers(HttpMethod.GET, MicrosoftSsoController.INICIO, MicrosoftSsoController.RETORNO).permitAll()
                        .requestMatchers(HttpMethod.POST, MicrosoftSsoController.SESSAO).permitAll()

                        // Busca de salas exige login (consulta o calendário com o token do usuário);
                        // o cadastro de salas é restrito a ADMIN.
                        .requestMatchers("/api/salas/disponiveis", "/api/salas/*").authenticated()

                        .requestMatchers("/api/salas/admin/criar").hasAnyRole("ADMIN")
                        .requestMatchers("/api/graph/diagnostico/**").hasAnyRole("ADMIN", "USER")

                        .requestMatchers(HttpMethod.GET, "/api/usuarios").hasAnyRole("ADMIN")

                        .requestMatchers(HttpMethod.POST, "/api/usuarios").hasAnyRole("ADMIN")
                        // Reservas usam o calendário Microsoft (login Microsoft) ou o fluxo local legado.
                        .requestMatchers("/api/agendamento", "/api/agendamento/**").authenticated()
                        // O assistente ainda armazena Usuario local; não usar identidade SSO como ID (Parte 4).
                        .requestMatchers("/api/ollama/**")
                        .access((authentication, context) -> new AuthorizationDecision(

                                authentication.get().isAuthenticated()
                                        && !(authentication.get().getPrincipal() instanceof MicrosoftPrincipal)))
                        .anyRequest().authenticated()

                )
                .exceptionHandling(handler -> handler
                        .authenticationEntryPoint(authenticationEntryPoint())
                        .accessDeniedHandler(accessDeniedHandler())
                )
                .addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    /** Responde 401 com o modelo de erro padrão quando o token falta ou é inválido. */
    private org.springframework.security.web.AuthenticationEntryPoint authenticationEntryPoint() {
        return (request, response, authException) ->
                escreverErro(response, HttpServletResponse.SC_UNAUTHORIZED, 401,
                        "Token ausente ou inválido. Faça login novamente.");
    }

    /** Responde 403 com o modelo de erro padrão quando o perfil não permite a ação. */
    private AccessDeniedHandler accessDeniedHandler() {
        return (request, response, accessDeniedException) -> {
            var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            boolean microsoft = authentication != null && authentication.getPrincipal() instanceof MicrosoftPrincipal;
            boolean assistente = request.getRequestURI().matches("/api/ollama(?:/.*)?");
            escreverErro(response, HttpServletResponse.SC_FORBIDDEN, 403,
                    microsoft && assistente
                            ? "O assistente aguarda integração com Microsoft Graph."

                            : "O usuário não tem permissão para realizar essa ação.");
        };

    }

    private void escreverErro(
            HttpServletResponse response,
            int httpStatus,
            int status,
            String mensagem
    ) throws java.io.IOException {
        response.setStatus(httpStatus);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("""
                {"status":%d,"message":"%s","timestamp":"%s"}"""
                .formatted(status, mensagem, LocalDateTime.now()));
    }
}
