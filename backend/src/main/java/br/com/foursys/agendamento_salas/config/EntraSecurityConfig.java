package br.com.foursys.agendamento_salas.config;

import br.com.foursys.agendamento_salas.security.EntraIdentityService;
import br.com.foursys.agendamento_salas.security.EntraPrincipal;
import br.com.foursys.agendamento_salas.security.EntraSessionFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.cors.CorsConfigurationSource;
import java.time.Instant;
import java.util.UUID;

@Configuration
@ConditionalOnProperty(name = "app.auth.mode", havingValue = "entra")
public class EntraSecurityConfig {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }

    @Bean
    ClientRegistrationRepository entraRegistration(@Value("${app.entra.tenant-id}") String tenant,
            @Value("${app.entra.client-id}") String client, @Value("${app.entra.client-secret}") String secret,
            @Value("${app.entra.redirect-uri}") String redirect) {
        tenant = UUID.fromString(tenant).toString();
        UUID.fromString(client);
        if (secret.isBlank()) throw new IllegalArgumentException("Credencial Entra obrigatória");
        String base = "https://login.microsoftonline.com/" + tenant + "/oauth2/v2.0";
        var registration = ClientRegistration.withRegistrationId("entra").clientId(client).clientSecret(secret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri(redirect)
                .scope("openid", "profile", "email").authorizationUri(base + "/authorize")
                .tokenUri(base + "/token").jwkSetUri("https://login.microsoftonline.com/" + tenant + "/discovery/v2.0/keys")
                .issuerUri("https://login.microsoftonline.com/" + tenant + "/v2.0")
                .userNameAttributeName("oid").clientName("Microsoft Entra ID").build();
        return new InMemoryClientRegistrationRepository(registration);
    }

    @Bean
    SecurityFilterChain entraSecurity(HttpSecurity http,
            @org.springframework.beans.factory.annotation.Qualifier("corsConfigurationSource") CorsConfigurationSource cors,

            EntraIdentityService identity, @Value("${app.auth.frontend-url}") String frontend) throws Exception {
        var csrf = new HttpSessionCsrfTokenRepository();
        csrf.setHeaderName("X-XSRF-TOKEN");
        http.cors(c -> c.configurationSource(cors))
                .csrf(c -> c.csrfTokenRepository(csrf).csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                .requestCache(c -> c.disable())
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/auth/config", "/auth/csrf", "/oauth2/**", "/login/**", "/error").permitAll()
                        .requestMatchers("/auth/login").denyAll()
                        .requestMatchers(HttpMethod.POST, "/api/usuarios").denyAll()
                        .requestMatchers("/api/salas/admin/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/usuarios").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/salas/disponiveis", "/api/salas/ocupacoes", "/api/salas/*").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> error(res, 401))
                        .accessDeniedHandler((req, res, ex) -> error(res, 403)))
                .oauth2Login(o -> o.userInfoEndpoint(u -> u.oidcUserService(request ->
                                identity.authenticate(new OidcUserService().loadUser(request))))
                        .successHandler((req, res, auth) -> {
                            var principal = (EntraPrincipal) auth.getPrincipal();
                            Instant deadline = Instant.now().plusSeconds(1800);
                            if (principal.getIdToken().getExpiresAt().isBefore(deadline)) deadline = principal.getIdToken().getExpiresAt();
                            req.getSession().setMaxInactiveInterval(1800);
                            req.getSession().setAttribute(EntraSessionFilter.DEADLINE, deadline);
                            res.sendRedirect(frontend + "/portal?login=success");
                        }).failureHandler((req, res, ex) -> {
                            var session = req.getSession(false);
                            if (session != null) session.invalidate();
                            res.sendRedirect(frontend + "/portal?login=error");
                        }))
                .logout(l -> l.logoutUrl("/auth/logout").invalidateHttpSession(true).clearAuthentication(true)
                        .deleteCookies("JSESSIONID").logoutSuccessHandler((req, res, auth) -> res.setStatus(204)))
                .addFilterBefore(new EntraSessionFilter(), AuthorizationFilter.class);
        return http.build();
    }

    private static void error(jakarta.servlet.http.HttpServletResponse response, int status) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"status\":" + status + ",\"message\":\"" +
                (status == 401 ? "Sessão ausente ou expirada." : "Acesso não permitido.") +
                "\",\"timestamp\":\"" + java.time.LocalDateTime.now() + "\"}");
    }
}
