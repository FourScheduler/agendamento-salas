package br.com.foursys.agendamento_salas.integration.graph;

import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.util.Optional;

/**
 * Guarda no backend o token do Microsoft Graph (acesso + renovação) de cada usuário, por {@code tid:oid}.
 * O token nunca vai para o navegador nem para o JWT da aplicação.
 *
 * <p>Há duas implementações, escolhidas por {@code app.graph.token-store}:
 * <ul>
 *   <li>{@code memoria} (padrão): vale só dentro do processo; ao reiniciar, todos entram de novo.
 *       Indicada para desenvolvimento e testes.</li>
 *   <li>{@code arquivo}: grava o token cifrado (AES-GCM) numa pasta que pode ser compartilhada entre
 *       instâncias; sobrevive a reinício e tem validade.</li>
 * </ul>
 */
public interface GraphTokenStore {

    void salvar(String chave, OAuth2AuthorizedClient cliente);

    Optional<OAuth2AuthorizedClient> buscar(String chave);

    void remover(String chave);

    /** Deriva a chave {@code tid:oid} do usuário autenticado (retorno do SSO ou JWT da aplicação). */
    static String chaveDe(Authentication autenticacao) {
        if (autenticacao == null) {
            return null;
        }
        Object principal = autenticacao.getPrincipal();
        if (principal instanceof MicrosoftPrincipal microsoft) {
            return microsoft.username();
        }
        if (principal instanceof OidcUser oidc) {
            String tid = oidc.getIdToken().getClaimAsString("tid");
            String oid = oidc.getIdToken().getClaimAsString("oid");
            return tid == null || oid == null ? null : tid + ":" + oid;
        }
        return null;
    }
}
