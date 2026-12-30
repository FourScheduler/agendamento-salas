package br.com.foursys.agendamento_salas.integration.graph;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;

/**
 * Em vez de manter o token do Graph na sessão HTTP (que o SSO descarta em 60 s), entrega-o ao
 * {@link GraphTokenStore}, onde ele sobrevive ao login e pode ser renovado depois.
 */
public class GraphAuthorizedClientRepository implements OAuth2AuthorizedClientRepository {

    private final GraphTokenStore store;

    public GraphAuthorizedClientRepository(GraphTokenStore store) {
        this.store = store;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(
            String clientRegistrationId, Authentication principal, HttpServletRequest request) {
        String chave = GraphTokenStore.chaveDe(principal);
        return chave == null ? null : (T) store.buscar(chave).orElse(null);
    }

    @Override
    public void saveAuthorizedClient(OAuth2AuthorizedClient cliente, Authentication principal,
                                     HttpServletRequest request, HttpServletResponse response) {
        String chave = GraphTokenStore.chaveDe(principal);
        if (chave != null) {
            store.salvar(chave, cliente);
        }
    }

    @Override
    public void removeAuthorizedClient(String clientRegistrationId, Authentication principal,
                                       HttpServletRequest request, HttpServletResponse response) {
        String chave = GraphTokenStore.chaveDe(principal);
        if (chave != null) {
            store.remover(chave);
        }
    }
}
