package br.com.foursys.agendamento_salas.port.out;

import br.com.foursys.agendamento_salas.domain.Usuario;

import java.util.List;
import java.util.Optional;

public interface UsuarioRepositoryPort {
    Usuario salvar (Usuario usuario);
    Optional<Usuario> buscarPorId(Long id);
    Optional<Usuario> buscarUsuarioEmail(String username);
    Optional<Usuario> buscarPorIdentidadeMicrosoft(String tenantId, String objectId);

    List<Usuario> buscarTodos();
}
