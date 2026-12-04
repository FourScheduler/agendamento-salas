package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.domain.Usuario;
import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import br.com.foursys.agendamento_salas.exception.UsuarioSemPermissaoException;
import br.com.foursys.agendamento_salas.infrastructure.persistence.adapter.UsuarioRepositoryAdapter;
import br.com.foursys.agendamento_salas.infrastructure.persistence.repository.UsuarioJpaRepository;
import br.com.foursys.agendamento_salas.service.AgendamentoService;
import br.com.foursys.agendamento_salas.service.UsuarioService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;

@Transactional
class EntraUsuarioAuthorizationIntegrationTest extends EntraTestSupport {
    @Autowired EntraIdentityService identity;
    @Autowired UsuarioJpaRepository repository;
    @Autowired UsuarioRepositoryAdapter adapter;
    @Autowired UsuarioService usuarios;
    @Autowired AgendamentoService agendamentos;

    @Test
    void adapterIdEEmailUsamPerfilDaSessaoSemAlterarEntidadePersistida() {
        var claims = claims();
        claims.put("roles", List.of("ADMIN"));
        var admin = identity.authenticate(oidc(claims));
        var stored = repository.findById(admin.getId()).orElseThrow();
        setAuthentication(admin);
        assertThat(adapter.buscarPorId(admin.getId()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.ADMIN);
        assertThat(adapter.buscarUsuarioEmail(admin.getUsername()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.ADMIN);
        assertThat(usuarios.buscarPorId(admin.getId()).getPerfilUsuario()).isEqualTo(PerfilUsuario.ADMIN);
        assertThat(usuarios.buscarPorEmail(admin.getUsername()).getPerfilUsuario()).isEqualTo(PerfilUsuario.ADMIN);
        assertThat(stored.getPerfilUsuario()).isEqualTo(PerfilUsuario.USER);
        claims.remove("roles");
        var user = identity.authenticate(oidc(claims));
        setAuthentication(user);
        assertThat(adapter.buscarPorId(user.getId()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.USER);
        assertThat(adapter.buscarUsuarioEmail(user.getUsername()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.USER);
        assertThat(repository.findById(user.getId()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.USER);
    }

    @Test
    void adminNaoPromoveOutroUsuarioEPerfilAntigoDoBancoNaoConcedeAdminSemSessaoEntraCorrespondente() {
        var claims = claims();
        claims.put("roles", List.of("ADMIN"));
        var admin = identity.authenticate(oidc(claims));
        var other = identity.authenticate(oidc(claims()));
        var stored = repository.findById(other.getId()).orElseThrow();
        stored.setPerfilUsuario(PerfilUsuario.ADMIN);
        repository.flush();
        setAuthentication(admin);
        assertThat(adapter.buscarPorId(other.getId()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.USER);
        SecurityContextHolder.clearContext();
        assertThat(adapter.buscarPorId(other.getId()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.USER);
        var fakeAdmin = User.withUsername(other.getUsername()).password("fake").roles("ADMIN").build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(fakeAdmin, null, fakeAdmin.getAuthorities()));
        assertThat(adapter.buscarUsuarioEmail(other.getUsername()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.USER);
        assertThat(stored.getPerfilUsuario()).isEqualTo(PerfilUsuario.ADMIN);
    }

    @Test
    void preservaPerfilLocalSemTenant() {
        var local = repository.saveAndFlush(Usuario.builder().email("local-" + java.util.UUID.randomUUID() + "@example.invalid")
                .nome("Local").password("fake").perfilUsuario(PerfilUsuario.ADMIN).build());
        assertThat(adapter.buscarPorId(local.getId()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.ADMIN);
        assertThat(adapter.buscarUsuarioEmail(local.getEmail()).orElseThrow().getPerfilUsuario()).isEqualTo(PerfilUsuario.ADMIN);
    }

    @Test
    void autorizacaoDoServicoDeReservasUsaAdapterComPerfilDaSessaoAtual() {
        var claims = claims();
        claims.put("roles", List.of("ADMIN"));
        var admin = identity.authenticate(oidc(claims));
        setAuthentication(admin);
        assertThatCode(() -> agendamentos.buscaAgendamentos(admin.getId(), true)).doesNotThrowAnyException();
        claims.remove("roles");
        var user = identity.authenticate(oidc(claims));
        setAuthentication(user);
        assertThatThrownBy(() -> agendamentos.buscaAgendamentos(user.getId(), true))
                .isInstanceOf(UsuarioSemPermissaoException.class);
        assertThatCode(() -> agendamentos.buscaAgendamentos(user.getId(), false)).doesNotThrowAnyException();
        // A sessão administrativa antiga permanece independente do novo login USER.
        setAuthentication(admin);
        assertThatCode(() -> agendamentos.buscaAgendamentos(admin.getId(), true)).doesNotThrowAnyException();
    }
}
