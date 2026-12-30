package br.com.foursys.agendamento_salas.integration.graph;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ArquivoCifradoGraphTokenStoreTests {

    private static final String ID = "8f3cafe0-bbf4-49a1-b476-76d5e343c5bc:3d54525b-ea1c-4afa-93fe-ac7771ca3c5d";
    private static final Instant AGORA = Instant.parse("2027-01-04T12:00:00Z");

    @TempDir
    Path pasta;

    private final byte[] chave = new byte[32];
    private final ClientRegistration registro = ClientRegistration.withRegistrationId("entra")
            .clientId("cliente").clientSecret("segredo")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("http://localhost/retorno")
            .authorizationUri("https://login/authorize").tokenUri("https://login/token")
            .build();

    @BeforeEach
    void preparar() {
        for (int i = 0; i < chave.length; i++) {
            chave[i] = (byte) (i + 1);
        }
    }

    private ArquivoCifradoGraphTokenStore store(byte[] chaveUsada, Clock relogio) {
        return new ArquivoCifradoGraphTokenStore(pasta, chaveUsada, Duration.ofDays(90), registro, relogio);
    }

    private static Clock relogioEm(Instant instante) {
        return Clock.fixed(instante, ZoneOffset.UTC);
    }

    private OAuth2AuthorizedClient cliente() {
        OAuth2AccessToken acesso = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "acesso-secreto",
                AGORA, AGORA.plusSeconds(3600), Set.of("Calendars.ReadWrite"));
        return new OAuth2AuthorizedClient(registro, ID, acesso, new OAuth2RefreshToken("renovacao-secreta", AGORA));
    }

    @Test
    void guardaELeOTokenDeVolta() {
        ArquivoCifradoGraphTokenStore store = store(chave, relogioEm(AGORA));

        store.salvar(ID, cliente());

        OAuth2AuthorizedClient lido = store.buscar(ID).orElseThrow();
        assertThat(lido.getAccessToken().getTokenValue()).isEqualTo("acesso-secreto");
        assertThat(lido.getAccessToken().getExpiresAt()).isEqualTo(AGORA.plusSeconds(3600));
        assertThat(lido.getAccessToken().getScopes()).containsExactly("Calendars.ReadWrite");
        assertThat(lido.getRefreshToken().getTokenValue()).isEqualTo("renovacao-secreta");
        assertThat(lido.getPrincipalName()).isEqualTo(ID);
        assertThat(lido.getClientRegistration().getRegistrationId()).isEqualTo("entra");
    }

    @Test
    void naoGravaNadaLegivelNoDisco() throws IOException {
        store(chave, relogioEm(AGORA)).salvar(ID, cliente());

        try (Stream<Path> arquivos = Files.list(pasta)) {
            List<Path> lista = arquivos.toList();
            assertThat(lista).hasSize(1);
            String conteudo = new String(Files.readAllBytes(lista.get(0)), StandardCharsets.ISO_8859_1);
            assertThat(conteudo).doesNotContain("renovacao-secreta", "acesso-secreto", "8f3cafe0");
            assertThat(lista.get(0).getFileName().toString()).doesNotContain("8f3cafe0");
        }
    }

    @Test
    void duasInstanciasComAMesmaChaveELeituraCompartilhamOToken() {
        store(chave, relogioEm(AGORA)).salvar(ID, cliente());

        ArquivoCifradoGraphTokenStore outraInstancia = store(chave.clone(), relogioEm(AGORA));

        assertThat(outraInstancia.buscar(ID)).isPresent();
    }

    @Test
    void comChaveErradaNaoLeNada() {
        store(chave, relogioEm(AGORA)).salvar(ID, cliente());
        byte[] outraChave = new byte[32];
        outraChave[0] = 9;

        assertThat(store(outraChave, relogioEm(AGORA)).buscar(ID)).isEmpty();
    }

    @Test
    void arquivoCopiadoParaOutroUsuarioNaoAbre() throws IOException {
        ArquivoCifradoGraphTokenStore store = store(chave, relogioEm(AGORA));
        store.salvar(ID, cliente());
        store.salvar("outro:usuario", cliente());
        Path doDono;
        Path doOutro;
        try (Stream<Path> arquivos = Files.list(pasta)) {
            List<Path> lista = arquivos.toList();
            // ordem de listagem irrelevante: trocamos o conteudo entre os dois e nenhum pode abrir
            doDono = lista.get(0);
            doOutro = lista.get(1);
        }
        byte[] a = Files.readAllBytes(doDono);
        byte[] b = Files.readAllBytes(doOutro);
        Files.write(doDono, b);
        Files.write(doOutro, a);

        assertThat(store.buscar(ID)).isEmpty();
        assertThat(store.buscar("outro:usuario")).isEmpty();
    }

    @Test
    void arquivoAdulteradoEhIgnorado() throws IOException {
        ArquivoCifradoGraphTokenStore store = store(chave, relogioEm(AGORA));
        store.salvar(ID, cliente());
        try (Stream<Path> arquivos = Files.list(pasta)) {
            Path arquivo = arquivos.findFirst().orElseThrow();
            byte[] bytes = Files.readAllBytes(arquivo);
            bytes[bytes.length - 1] ^= 0x01;
            Files.write(arquivo, bytes);
        }

        assertThat(store.buscar(ID)).isEmpty();
    }

    @Test
    void tokenVencidoEhApagadoENaoEDevolvido() throws IOException {
        store(chave, relogioEm(AGORA)).salvar(ID, cliente());
        ArquivoCifradoGraphTokenStore depois = store(chave, relogioEm(AGORA.plus(Duration.ofDays(91))));

        assertThat(depois.buscar(ID)).isEmpty();
        try (Stream<Path> arquivos = Files.list(pasta)) {
            assertThat(arquivos.toList()).isEmpty();
        }
    }

    @Test
    void naoVenceDentroDaValidade() {
        store(chave, relogioEm(AGORA)).salvar(ID, cliente());

        assertThat(store(chave, relogioEm(AGORA.plus(Duration.ofDays(89)))).buscar(ID)).isPresent();
    }

    @Test
    void removerApagaOToken() {
        ArquivoCifradoGraphTokenStore store = store(chave, relogioEm(AGORA));
        store.salvar(ID, cliente());

        store.remover(ID);

        assertThat(store.buscar(ID)).isEmpty();
    }

    @Test
    void regravarSubstituiOTokenAnterior() {
        ArquivoCifradoGraphTokenStore store = store(chave, relogioEm(AGORA));
        store.salvar(ID, cliente());
        OAuth2AccessToken novo = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "acesso-novo",
                AGORA, AGORA.plusSeconds(3600), Set.of("Calendars.ReadWrite"));
        store.salvar(ID, new OAuth2AuthorizedClient(registro, ID, novo, null));

        OAuth2AuthorizedClient lido = store.buscar(ID).orElseThrow();
        assertThat(lido.getAccessToken().getTokenValue()).isEqualTo("acesso-novo");
        assertThat(lido.getRefreshToken()).isNull();
    }

    @Test
    void recusaChaveComTamanhoErrado() {
        assertThatThrownBy(() -> store(new byte[16], relogioEm(AGORA)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GRAPH_TOKEN_CHAVE");
    }
}
