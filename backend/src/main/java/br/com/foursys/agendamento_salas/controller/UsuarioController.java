package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.dto.response.UsuarioResponse;
import br.com.foursys.agendamento_salas.security.Solicitante;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/usuarios")
public class UsuarioController {

    /** Perfil do próprio usuário Microsoft autenticado, usado pelo frontend após o SSO. */
    @GetMapping("/me")
    public ResponseEntity<UsuarioResponse> buscarMe(Authentication authentication) {
        Solicitante solicitante = Solicitante.de(authentication);
        return ResponseEntity.ok(new UsuarioResponse(
                null, solicitante.email(), solicitante.nome(), solicitante.perfil()));
    }
}
