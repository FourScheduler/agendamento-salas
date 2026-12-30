package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.dto.response.UsuarioResponse;
import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UsuarioControllerTest {
    @Test
    void meRetornaPerfilMicrosoftSemUsuarioLocal() {
        MicrosoftPrincipal principal = new MicrosoftPrincipal("tenant-1", "objeto-1", "ana@foursys.com.br", "Ana", true);
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, principal.authorities());
        var response = new UsuarioController().buscarMe(authentication);
        assertEquals(200, response.getStatusCode().value());
        assertEquals(new UsuarioResponse(null, "ana@foursys.com.br", "Ana", PerfilUsuario.ADMIN), response.getBody());
    }
}
