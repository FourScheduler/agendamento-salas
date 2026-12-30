package br.com.foursys.agendamento_salas.integration.graph;

import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Guarda no backend o token do Microsoft Graph (acesso + renovação) de cada usuário, por {@code tid:oid}.
 * O token nunca vai para o navegador nem para o JWT da aplicação.
 *
 * <p>Limitação consciente desta primeira etapa: a memória é local ao processo. Ao reiniciar ou com mais
 * de uma instância, o usuário precisa entrar de novo. Antes de produção, trocar por armazenamento
 * compartilhado e criptografado (decisão registrada em docs/arquitetura.md).
 */
@Component
public class GraphTokenStore {

    private final Map<String, OAuth2AuthorizedClient> clientes = new ConcurrentHashMap<>();

    public void salvar(String chave, OAuth2AuthorizedClient cliente) {
        clientes.put(chave, cliente);
    }

    public Optional<OAuth2AuthorizedClient> buscar(String chave) {
        return Optional.ofNullable(clientes.get(chave));
    }

    public void remover(String chave) {
        clientes.remove(chave);
    }

    /** Deriva a chave {@code tid:oid} do usuário autenticado (retorno do SSO ou JWT da aplicação). */
    public static String chaveDe(Authentication autenticacao) {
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
