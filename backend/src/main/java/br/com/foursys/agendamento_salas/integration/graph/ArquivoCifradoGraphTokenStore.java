package br.com.foursys.agendamento_salas.integration.graph;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

/**
 * Guarda o token do Graph em arquivos cifrados (AES-256-GCM), um por usuário, numa pasta que pode ser
 * compartilhada entre instâncias. Sobrevive a reinício do backend.
 *
 * <ul>
 *   <li>A chave de cifra vem de {@code GRAPH_TOKEN_CHAVE} (32 bytes em Base64), nunca do código.</li>
 *   <li>O identificador do usuário entra como dado autenticado da cifra: um arquivo copiado para o nome
 *       de outra pessoa não abre.</li>
 *   <li>Cada token tem validade ({@code app.graph.token-validade-dias}, padrão 90, igual ao refresh
 *       token da Microsoft), contada a partir da última gravação; vencido, é apagado e o usuário entra
 *       de novo.</li>
 *   <li>Arquivo ilegível, adulterado ou cifrado com outra chave é tratado como "sem token".</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "app.graph.token-store", havingValue = "arquivo")
public class ArquivoCifradoGraphTokenStore implements GraphTokenStore {

    private static final Logger LOG = LoggerFactory.getLogger(ArquivoCifradoGraphTokenStore.class);
    private static final int TAMANHO_IV = 12;
    private static final int TAMANHO_TAG_BITS = 128;

    private final Path pasta;
    private final SecretKeySpec chave;
    private final Duration validade;
    private final ClientRegistration registro;
    private final Clock relogio;
    private final SecureRandom aleatorio = new SecureRandom();

    @Autowired
    public ArquivoCifradoGraphTokenStore(
            @Value("${app.graph.token-pasta:./dados/graph-tokens}") String pasta,
            @Value("${app.graph.token-chave:}") String chaveBase64,
            @Value("${app.graph.token-validade-dias:90}") long validadeDias,
            ObjectProvider<ClientRegistration> registro) {
        this(Path.of(pasta), decodificarChave(chaveBase64), Duration.ofDays(validadeDias),
                registro.getIfAvailable(() -> {
                    throw new IllegalStateException(
                            "app.graph.token-store=arquivo exige o login Microsoft ligado (ENTRA_ENABLED=true).");
                }), Clock.systemUTC());
    }

    public ArquivoCifradoGraphTokenStore(
            Path pasta, byte[] chave, Duration validade, ClientRegistration registro, Clock relogio) {
        if (chave == null || chave.length != 32) {
            throw new IllegalArgumentException(
                    "Defina GRAPH_TOKEN_CHAVE com 32 bytes em Base64 (ex.: openssl rand -base64 32).");
        }
        this.pasta = pasta;
        this.chave = new SecretKeySpec(chave, "AES");
        this.validade = validade;
        this.registro = registro;
        this.relogio = relogio;
        try {
            Files.createDirectories(pasta);
        } catch (IOException ex) {
            throw new IllegalStateException("Não foi possível criar a pasta de tokens do Graph.", ex);
        }
    }

    private static byte[] decodificarChave(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalArgumentException(
                    "Defina GRAPH_TOKEN_CHAVE com 32 bytes em Base64 (ex.: openssl rand -base64 32).");
        }
        try {
            return Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("GRAPH_TOKEN_CHAVE não é um Base64 válido.", ex);
        }
    }

    @Override
    public void salvar(String id, OAuth2AuthorizedClient cliente) {
        Properties dados = new Properties();
        OAuth2AccessToken acesso = cliente.getAccessToken();
        dados.setProperty("principal", cliente.getPrincipalName());
        dados.setProperty("acesso", acesso.getTokenValue());
        dados.setProperty("acessoEmitidoEm", texto(acesso.getIssuedAt()));
        dados.setProperty("acessoExpiraEm", texto(acesso.getExpiresAt()));
        dados.setProperty("escopos", String.join(" ", acesso.getScopes()));
        OAuth2RefreshToken renovacao = cliente.getRefreshToken();
        if (renovacao != null) {
            dados.setProperty("renovacao", renovacao.getTokenValue());
            dados.setProperty("renovacaoEmitidoEm", texto(renovacao.getIssuedAt()));
        }
        dados.setProperty("validoAte", relogio.instant().plus(validade).toString());

        try {
            StringWriter saida = new StringWriter();
            dados.store(saida, null);
            byte[] cifrado = cifrar(id, saida.toString().getBytes(StandardCharsets.UTF_8));
            gravar(arquivoDe(id), cifrado);
        } catch (IOException | GeneralSecurityException ex) {
            throw new IllegalStateException("Falha ao guardar o token do Graph.", ex);
        }
    }

    @Override
    public Optional<OAuth2AuthorizedClient> buscar(String id) {
        Path arquivo = arquivoDe(id);
        if (!Files.exists(arquivo)) {
            return Optional.empty();
        }
        try {
            byte[] claro = decifrar(id, Files.readAllBytes(arquivo));
            Properties dados = new Properties();
            dados.load(new StringReader(new String(claro, StandardCharsets.UTF_8)));

            Instant validoAte = Instant.parse(dados.getProperty("validoAte"));
            if (!validoAte.isAfter(relogio.instant())) {
                remover(id);
                return Optional.empty();
            }
            return Optional.of(reconstruir(dados));
        } catch (IOException | GeneralSecurityException | RuntimeException ex) {
            // Adulterado, outra chave ou formato antigo: não vaza detalhe, o usuário apenas entra de novo.
            LOG.warn("Token do Graph ilegível; será necessário novo login ({}).", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    @Override
    public void remover(String id) {
        try {
            Files.deleteIfExists(arquivoDe(id));
        } catch (IOException ex) {
            LOG.warn("Não foi possível apagar o token do Graph de um usuário.");
        }
    }

    private OAuth2AuthorizedClient reconstruir(Properties dados) {
        Set<String> escopos = new LinkedHashSet<>();
        String lista = dados.getProperty("escopos", "").trim();
        if (!lista.isEmpty()) {
            escopos.addAll(java.util.Arrays.asList(lista.split(" ")));

        }
        OAuth2AccessToken acesso = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER, dados.getProperty("acesso"),
                instante(dados.getProperty("acessoEmitidoEm")), instante(dados.getProperty("acessoExpiraEm")),
                escopos);
        OAuth2RefreshToken renovacao = dados.getProperty("renovacao") == null ? null
                : new OAuth2RefreshToken(dados.getProperty("renovacao"),
                        instante(dados.getProperty("renovacaoEmitidoEm")));
        return new OAuth2AuthorizedClient(registro, dados.getProperty("principal"), acesso, renovacao);
    }

    private static String texto(Instant instante) {
        return instante == null ? "" : instante.toString();
    }

    private static Instant instante(String texto) {
        return texto == null || texto.isBlank() ? null : Instant.parse(texto);
    }

    /** Nome do arquivo = hash do id: nada de {@code tid:oid} no disco e sem caracteres inválidos. */
    private Path arquivoDe(String id) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(id.getBytes(StandardCharsets.UTF_8));
            return pasta.resolve(HexFormat.of().formatHex(hash) + ".tok");
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private byte[] cifrar(String id, byte[] claro) throws GeneralSecurityException {
        byte[] iv = new byte[TAMANHO_IV];
        aleatorio.nextBytes(iv);
        Cipher cifra = Cipher.getInstance("AES/GCM/NoPadding");
        cifra.init(Cipher.ENCRYPT_MODE, chave, new GCMParameterSpec(TAMANHO_TAG_BITS, iv));
        cifra.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        byte[] cifrado = cifra.doFinal(claro);
        byte[] saida = new byte[iv.length + cifrado.length];
        System.arraycopy(iv, 0, saida, 0, iv.length);
        System.arraycopy(cifrado, 0, saida, iv.length, cifrado.length);
        return saida;
    }

    private byte[] decifrar(String id, byte[] entrada) throws GeneralSecurityException {
        if (entrada.length <= TAMANHO_IV) {
            throw new GeneralSecurityException("Arquivo curto demais");
        }
        Cipher cifra = Cipher.getInstance("AES/GCM/NoPadding");
        cifra.init(Cipher.DECRYPT_MODE, chave, new GCMParameterSpec(TAMANHO_TAG_BITS, entrada, 0, TAMANHO_IV));
        cifra.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        return cifra.doFinal(entrada, TAMANHO_IV, entrada.length - TAMANHO_IV);
    }

    /** Grava em arquivo temporário e troca de uma vez, para outra instância nunca ler o arquivo pela metade. */
    private void gravar(Path destino, byte[] conteudo) throws IOException {
        Path temporario = Files.createTempFile(pasta, "tmp-", ".part");
        try {
            Files.write(temporario, conteudo);
            try {
                Files.move(temporario, destino, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporario, destino, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporario);
        }
    }
}
