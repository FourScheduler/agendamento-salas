package br.com.foursys.agendamento_salas.security;

import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SolicitanteTest {
    @Test
    void usuarioMicrosoftViraSolicitanteComChaveTidOid() {
        MicrosoftPrincipal principal = new MicrosoftPrincipal("tenant-1", "objeto-1", "ana@foursys.com.br", "Ana", true);
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, principal.authorities());
        Solicitante solicitante = Solicitante.de(authentication);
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
    void rejeitaAutenticacaoAusenteOuPrincipalDesconhecido() {
        assertThatThrownBy(() -> Solicitante.de((org.springframework.security.core.Authentication) null)
).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        assertThatThrownBy(() -> Solicitante.de(new TestingAuthenticationToken("ana", null, "ROLE_USER")))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }
}
