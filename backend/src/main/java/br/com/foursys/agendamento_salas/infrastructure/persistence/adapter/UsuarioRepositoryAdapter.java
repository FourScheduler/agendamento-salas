package br.com.foursys.agendamento_salas.infrastructure.persistence.adapter;

import br.com.foursys.agendamento_salas.domain.Usuario;
import br.com.foursys.agendamento_salas.infrastructure.persistence.repository.UsuarioJpaRepository;
import br.com.foursys.agendamento_salas.port.out.UsuarioRepositoryPort;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
public class UsuarioRepositoryAdapter implements UsuarioRepositoryPort {

    private final UsuarioJpaRepository repository;

    public UsuarioRepositoryAdapter(UsuarioJpaRepository repository) {
        this.repository = repository;
    }

    @Override
    public Usuario salvar(Usuario usuario) {
        return repository.save(usuario);
    }

    @Override
    public Optional<Usuario> buscarPorId(Long id) {
        return repository.findById(id).map(this::perfilDaSessao);

    }

    @Override
    public Optional<Usuario> buscarUsuarioEmail(String email) {
        return repository.findByEmail(email).map(this::perfilDaSessao);

    }

    private Usuario perfilDaSessao(Usuario usuario) {
        if (usuario.getTenantId() == null) return usuario;
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean admin = auth != null && auth.getPrincipal() instanceof br.com.foursys.agendamento_salas.security.EntraPrincipal principal
                && usuario.getId().equals(principal.getId())
                && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        return Usuario.builder().id(usuario.getId()).email(usuario.getEmail()).nome(usuario.getNome())
                .tenantId(usuario.getTenantId()).objectId(usuario.getObjectId())
                .perfilUsuario(admin ? br.com.foursys.agendamento_salas.enums.PerfilUsuario.ADMIN
                        : br.com.foursys.agendamento_salas.enums.PerfilUsuario.USER).build();
    }

    @Override
    public List<Usuario> buscarTodos() {

        return repository.findAllByOrderByNomeAsc();
    }

}
