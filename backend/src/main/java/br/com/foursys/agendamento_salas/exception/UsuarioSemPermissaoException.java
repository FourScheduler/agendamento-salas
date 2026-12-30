package br.com.foursys.agendamento_salas.exception;

public class UsuarioSemPermissaoException extends RuntimeException {
    public UsuarioSemPermissaoException() {
        super("O usuário não tem permissão para realizar essa ação.");
    }
}
