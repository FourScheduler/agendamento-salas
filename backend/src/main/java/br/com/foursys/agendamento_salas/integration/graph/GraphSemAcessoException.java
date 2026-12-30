package br.com.foursys.agendamento_salas.integration.graph;

/** O usuário não tem token do Graph guardado (ou a renovação falhou): precisa entrar de novo com a Microsoft. */
public class GraphSemAcessoException extends RuntimeException {

    public GraphSemAcessoException() {
        super("Acesso à agenda Microsoft indisponível. Entre novamente com a conta Microsoft.");
    }
}
