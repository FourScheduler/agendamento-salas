package br.com.foursys.agendamento_salas.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Criptografia real com chaves efêmeras locais, não tokens emitidos pelo Entra.
 * A factory e seus validators permanecem padrão; só o endereço JWKS é local.
 * Os testes HTTP usam a chain de produção. O cliente de token sentinela serve
 * exclusivamente para provar que callbacks inválidos não chegam à troca de código.
 */
@AutoConfigureMockMvc
@Import(EntraOidcValidationTest.TokenExchangeGuard.class)
class EntraOidcValidationTest extends EntraTestSupport {
    private static final String KEY_ID = "chave-local-confiavel";
    private static RSAKey trustedKey;
    private static RSAKey untrustedKey;
    private static HttpServer jwksServer;
    private static final AtomicInteger jwksRequests = new AtomicInteger();

    @Autowired MockMvc mvc;
    @Autowired ClientRegistrationRepository registrations;
    @Autowired AtomicInteger tokenExchanges;

    private JwtDecoder decoder;
    private String issuer;

    @BeforeAll
    static void iniciarJwksLocal() throws Exception {
        trustedKey = new RSAKeyGenerator(2048).keyID(KEY_ID).generate();
        // Mesmo kid: a rejeição deve decorrer da assinatura, não de chave ausente.
        untrustedKey = new RSAKeyGenerator(2048).keyID(KEY_ID).generate();
        byte[] publicJwks = new JWKSet(trustedKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        jwksServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwksServer.createContext("/jwks", exchange -> {
            jwksRequests.incrementAndGet();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, publicJwks.length);
            try (var output = exchange.getResponseBody()) {
                output.write(publicJwks);
            }
        });
        jwksServer.start();
    }

    @AfterAll
    static void pararJwksLocal() {
        if (jwksServer != null) jwksServer.stop(0);
    }

    @BeforeEach
    void decoderPadraoComRegistroDaAplicacao() {
        var production = registrations.findByRegistrationId("entra");
        issuer = production.getProviderDetails().getIssuerUri();
        var localKeys = ClientRegistration.withClientRegistration(production)
                .jwkSetUri("http://127.0.0.1:" + jwksServer.getAddress().getPort() + "/jwks")
                .build();
        // Não chamar setJwtValidatorFactory nem substituir validators/algoritmos.
        decoder = new OidcIdTokenDecoderFactory().createDecoder(localKeys);
        assertThat(decoder).isInstanceOf(NimbusJwtDecoder.class);
        tokenExchanges.set(0);
    }

    private JWTClaimsSet.Builder validClaims() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder().issuer(issuer).subject("pessoa-ficticia")
                .audience(CLIENT).issueTime(Date.from(now.minusSeconds(30)))
                .expirationTime(Date.from(now.plusSeconds(600)))
                .claim("tid", TENANT).claim("oid", "33333333-3333-4333-8333-333333333333")
                .claim("acct", 0);
    }

    private String sign(JWTClaimsSet.Builder claims, RSAKey key) throws JOSEException {
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    @Test
    void aceitaTokenRs256ValidoComChavePublicaDoJwks() throws Exception {
        int before = jwksRequests.get();
        var jwt = decoder.decode(sign(validClaims(), trustedKey));
        assertThat(jwt.getSubject()).isEqualTo("pessoa-ficticia");
        assertThat(jwt.getIssuer().toString()).isEqualTo(issuer);
        assertThat(jwt.getAudience()).containsExactly(CLIENT);
        assertThat(jwksRequests.get()).isGreaterThan(before);
    }

    @Test
    void rejeitaIssuerErradoMesmoComAssinaturaValida() throws Exception {
        String token = sign(validClaims().issuer("https://login.microsoftonline.com/99999999-9999-4999-8999-999999999999/v2.0"), trustedKey);
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    @Test
    void rejeitaAudienceErradoMesmoComAssinaturaValida() throws Exception {
        String token = sign(validClaims().audience("outro-client"), trustedKey);
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    @Test
    void rejeitaExpiradoAlemDaToleranciaPadraoMesmoComAssinaturaValida() throws Exception {
        Instant now = Instant.now();
        String token = sign(validClaims().issueTime(Date.from(now.minusSeconds(1200)))
                .expirationTime(Date.from(now.minusSeconds(600))), trustedKey);
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    @Test
    void rejeitaAssinaturaDeOutraChaveMesmoComKidEClaimsCorretos() throws Exception {
        // Controle positivo na mesma instância antes do caso negativo.
        assertThat(decoder.decode(sign(validClaims(), trustedKey))).isNotNull();
        String token = sign(validClaims(), untrustedKey);
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class)
                .hasMessageContaining("signature");
    }

    @Test
    void rejeitaAuthorizedPartyErradaEmTokenComMultiplasAudiences() throws Exception {
        String token = sign(validClaims().audience(List.of(CLIENT, "outro-recurso"))
                .claim("azp", "outro-client"), trustedKey);
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ausente", "incorreto"})
    void callbackRejeitaStateAusenteOuIncorretoAntesDaTrocaDeCodigo(String scenario) throws Exception {
        // Criar a requisição de autorização e o state pela própria chain, não fixture de login.
        var start = mvc.perform(get("/oauth2/authorization/entra"))
                .andExpect(status().is3xxRedirection()).andReturn();
        String location = start.getResponse().getRedirectedUrl();
        assertThat(location).startsWith("https://login.microsoftonline.com/" + TENANT + "/oauth2/v2.0/authorize?");
        String state = UriUtils.decode(UriComponentsBuilder.fromUriString(location).build()
                .getQueryParams().getFirst("state"), StandardCharsets.UTF_8);

        assertThat(state).isNotBlank();
        var session = (MockHttpSession) start.getRequest().getSession(false);
        assertThat(session).isNotNull();
        assertThat(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)).isNull();

        var callback = get("/login/oauth2/code/entra").session(session).param("code", "codigo-ficticio-nao-trocavel");
        if (scenario.equals("incorreto")) callback.param("state", state + "-alterado");
        mvc.perform(callback).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost:4200/portal?login=error"));

        assertThat(tokenExchanges.get()).isZero();
        assertThat(session.isInvalid()).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        mvc.perform(get("/api/usuarios/me").cookie(new jakarta.servlet.http.Cookie("JSESSIONID", session.getId())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void controleStateCorretoAlcancaClienteSentinelaSemAcessarTenant() throws Exception {
        var start = mvc.perform(get("/oauth2/authorization/entra"))
                .andExpect(status().is3xxRedirection()).andReturn();
        // O navegador decodifica a query antes de entregar o parâmetro ao servlet.
        String state = UriUtils.decode(UriComponentsBuilder.fromUriString(start.getResponse().getRedirectedUrl())
                .build().getQueryParams().getFirst("state"), StandardCharsets.UTF_8);

        assertThat(state).isNotBlank();
        var session = (MockHttpSession) start.getRequest().getSession(false);
        mvc.perform(get("/login/oauth2/code/entra").session(session)
                        .param("code", "codigo-ficticio-nao-trocavel").param("state", state))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost:4200/portal?login=error"));
        // Não é login bem-sucedido: o cliente local interrompe deliberadamente o fluxo.
        assertThat(tokenExchanges.get()).isEqualTo(1);
        assertThat(session.isInvalid()).isTrue();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TokenExchangeGuard {

        @Bean
        AtomicInteger tokenExchanges() {
            return new AtomicInteger();
        }

        @Bean
        OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> noTokenExchange(AtomicInteger tokenExchanges) {
            return request -> {
                tokenExchanges.incrementAndGet();
                throw new org.springframework.security.oauth2.core.OAuth2AuthenticationException("troca_interrompida_pelo_teste");

            };
        }
    }
}
