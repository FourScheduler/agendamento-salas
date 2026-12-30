package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.domain.Usuario;
import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SolicitanteTest {

    private final SecurityUtils securityUtils = new SecurityUtils();

    @AfterEach
    void limparContexto() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void usuarioMicrosoftViraSolicitanteComChaveTidOidSemPrecisarDeUsuarioLocal() {
        MicrosoftPrincipal principal = new MicrosoftPrincipal("tenant-1", "objeto-1", "ana@foursys.com.br", "Ana", true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));

        Solicitante solicitante = securityUtils.solicitante();

        assertThat(solicitante).isEqualTo(new Solicitante("tenant-1:objeto-1", "ana@foursys.com.br", "Ana", true));
        assertThat(solicitante.perfil()).isEqualTo(PerfilUsuario.ADMIN);
    }

    @Test
    void usuarioMicrosoftSemPapelAdminEUser() {
        MicrosoftPrincipal principal = new MicrosoftPrincipal("t", "o", "bia@foursys.com.br", "Bia", false);

        assertThat(Solicitante.de(principal).admin()).isFalse();
        assertThat(Solicitante.de(principal).perfil()).isEqualTo(PerfilUsuario.USER);
    }

    @Test
    void usuarioLocalViraSolicitanteComChaveLocalEPerfilDoCadastro() {
        Usuario usuario = Usuario.builder().id(5L).email("admin@foursys.com.br").nome("Admin")
                .perfilUsuario(PerfilUsuario.ADMIN).build();
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(new CustomUserDetails(usuario), null, "ROLE_ADMIN"));

        assertThat(securityUtils.solicitante())
                .isEqualTo(new Solicitante("local:5", "admin@foursys.com.br", "Admin", true));
    }

    @Test
    void usuarioLocalComumNaoEAdmin() {
        Usuario usuario = Usuario.builder().id(6L).email("user@foursys.com.br").nome("User")
                .perfilUsuario(PerfilUsuario.USER).build();

        assertThat(Solicitante.de(new CustomUserDetails(usuario)).admin()).isFalse();
    }

    @Test
    void falhaSemAutenticacaoOuComPrincipalDesconhecido() {
        assertThatThrownBy(securityUtils::solicitante).isInstanceOf(AuthenticationCredentialsNotFoundException.class);

        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("ana", null, "ROLE_USER"));
        assertThatThrownBy(securityUtils::solicitante).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void getDoUsuarioLocalNaoAceitaUsuarioMicrosoftPoisNaoHaIdNoBanco() {
        MicrosoftPrincipal principal = new MicrosoftPrincipal("t", "o", "bia@foursys.com.br", "Bia", false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));

        assertThatThrownBy(securityUtils::get).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }
}
