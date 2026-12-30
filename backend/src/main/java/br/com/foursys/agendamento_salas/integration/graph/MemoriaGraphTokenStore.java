package br.com.foursys.agendamento_salas.integration.graph;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Guarda os tokens só na memória do processo. Ao reiniciar ou com mais de uma instância, o usuário
 * precisa entrar de novo. Para desenvolvimento e testes.
 */
@Component
@ConditionalOnProperty(name = "app.graph.token-store", havingValue = "memoria", matchIfMissing = true)
public class MemoriaGraphTokenStore implements GraphTokenStore {

    private final Map<String, OAuth2AuthorizedClient> clientes = new ConcurrentHashMap<>();

    @Override
    public void salvar(String chave, OAuth2AuthorizedClient cliente) {
        clientes.put(chave, cliente);
    }

    @Override
    public Optional<OAuth2AuthorizedClient> buscar(String chave) {
        return Optional.ofNullable(clientes.get(chave));
    }

    @Override
    public void remover(String chave) {
        clientes.remove(chave);
    }
}
