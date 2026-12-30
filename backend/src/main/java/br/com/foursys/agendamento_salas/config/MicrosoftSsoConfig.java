package br.com.foursys.agendamento_salas.config;

import br.com.foursys.agendamento_salas.controller.MicrosoftSsoController;
import br.com.foursys.agendamento_salas.integration.graph.GraphAuthorizedClientRepository;
import br.com.foursys.agendamento_salas.integration.graph.GraphTokenStore;
import org.springframework.beans.factory.annotation.Value;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;

import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.util.Assert;

import java.net.URI;
import java.util.Set;
import java.util.UUID;

/**
 * Cadeia de segurança do login Microsoft (Entra ID). Só existe com
 * {@code app.entra.enabled=true}. Atende o início do fluxo
 * ({@code /oauth2/authorization/entra}) e o callback
 * ({@code /api/auth/sso/retorno/microsoft}); o restante da API segue na
 * cadeia principal, com JWT.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.entra.enabled", havingValue = "true")
public class MicrosoftSsoConfig {

    /** Registro do aplicativo no Entra. É um bean para o armazenamento de tokens também poder usá-lo. */
    @Bean
    ClientRegistration registroEntra(
            @Value("${app.entra.tenant-id}") String tenantId,
            @Value("${app.entra.client-id}") String clientId,
            @Value("${app.entra.client-secret}") String clientSecret,
            @Value("${app.entra.redirect-uri}") URI redirectUri
    ) {
        Assert.hasText(clientSecret, "Defina ENTRA_CLIENT_SECRET para habilitar o login Microsoft.");
        String tenant = UUID.fromString(tenantId).toString();
        validarRedirectUri(redirectUri);
        String autoridade = "https://login.microsoftonline.com/" + tenant;
        return ClientRegistration.withRegistrationId(MicrosoftSsoController.REGISTRO)

                .clientId(UUID.fromString(clientId).toString())
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .redirectUri(redirectUri.toString())
                // Calendars.ReadWrite (delegada): agenda do próprio usuário. offline_access: refresh token.
                .scope("openid", "profile", "Calendars.ReadWrite", "User.ReadBasic.All", "offline_access")


                .authorizationUri(autoridade + "/oauth2/v2.0/authorize")
                .tokenUri(autoridade + "/oauth2/v2.0/token")
                .issuerUri(autoridade + "/v2.0")
                .jwkSetUri(autoridade + "/discovery/v2.0/keys")
                .build();
    }

    @Bean
    @Order(1)
    SecurityFilterChain filtroMicrosoft(
            HttpSecurity http,
            MicrosoftSsoController controlador,
            GraphTokenStore graphTokenStore,
            ClientRegistration entra,
            @Value("${app.entra.tenant-id}") String tenantId
    ) throws Exception {
        String tenant = UUID.fromString(tenantId).toString();

        return http

                .securityMatcher(MicrosoftSsoController.INICIO, MicrosoftSsoController.RETORNO)
                .authorizeHttpRequests(requisicoes -> requisicoes.anyRequest().permitAll())
                .sessionManagement(sessao -> sessao.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .headers(headers -> headers.referrerPolicy(policy -> policy.policy(ReferrerPolicy.NO_REFERRER)))
                .oauth2Login(login -> login
                        .loginPage("/login")
                        .clientRegistrationRepository(new InMemoryClientRegistrationRepository(entra))
                        .authorizedClientRepository(new GraphAuthorizedClientRepository(graphTokenStore))

                        .authorizationEndpoint(endpoint -> endpoint.baseUri(MicrosoftSsoController.BASE_AUTORIZACAO))
                        .redirectionEndpoint(endpoint -> endpoint.baseUri(MicrosoftSsoController.RETORNO))
                        .successHandler((request, response, auth) ->
                                controlador.concluir(request, response, auth, tenant))
                        .failureHandler(controlador::falha))
                .build();
    }

    /** Aceita https, ou http só em localhost, e exige o caminho exato do retorno do SSO. */
    private static void validarRedirectUri(URI uri) {
        String host = uri.getHost();
        boolean httpLocal = "http".equals(uri.getScheme()) && host != null
                && Set.of("localhost", "127.0.0.1", "[::1]").contains(host);
        if ((!"https".equals(uri.getScheme()) && !httpLocal) || host == null
                || !MicrosoftSsoController.RETORNO.equals(uri.getRawPath())
                || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException(
                    "ENTRA_REDIRECT_URI deve apontar para " + MicrosoftSsoController.RETORNO + ".");
        }
    }
}
