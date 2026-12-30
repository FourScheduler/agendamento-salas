package br.com.foursys.agendamento_salas.integration.graph;

/**
 * O Microsoft Graph não respondeu a tempo ou recusou por excesso de chamadas (HTTP 429) mesmo após a
 * nova tentativa. É uma falha temporária: a API responde 503 e o usuário pode tentar de novo.
 */
public class GraphIndisponivelException extends RuntimeException {

    private final Long tentarNovamenteEmSegundos;

    public GraphIndisponivelException(String mensagem, Long tentarNovamenteEmSegundos, Throwable causa) {
        super(mensagem, causa);
        this.tentarNovamenteEmSegundos = tentarNovamenteEmSegundos;
    }

    /** Valor do cabeçalho {@code Retry-After} do Graph, quando informado. */
    public Long getTentarNovamenteEmSegundos() {
        return tentarNovamenteEmSegundos;
    }
}
