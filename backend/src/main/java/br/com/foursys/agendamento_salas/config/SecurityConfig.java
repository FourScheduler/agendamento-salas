package br.com.foursys.agendamento_salas.config;

import br.com.foursys.agendamento_salas.controller.MicrosoftSsoController;
import br.com.foursys.agendamento_salas.security.JwtAuthenticationFilter;
import jakarta.servlet.http.HttpServletResponse;


import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;



import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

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
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http
    ) throws Exception {

        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()

                        // Login Microsoft: com o SSO desligado, o controller responde "indisponível".
                        .requestMatchers(HttpMethod.GET, MicrosoftSsoController.INICIO, MicrosoftSsoController.RETORNO).permitAll()
                        .requestMatchers(HttpMethod.POST, MicrosoftSsoController.SESSAO).permitAll()

                        // Somente o fluxo Microsoft consulta salas e reservas.
                        .requestMatchers("/api/salas/disponiveis", "/api/salas/*").authenticated()

                        .requestMatchers("/api/agendamento", "/api/agendamento/**").authenticated()
                        // Assistente: a conversa fica na memória e pertence ao usuário Microsoft.


                        .requestMatchers("/api/ollama/**").authenticated()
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
            escreverErro(response, HttpServletResponse.SC_FORBIDDEN, 403,
                    "O usuário não tem permissão para realizar essa ação.");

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
