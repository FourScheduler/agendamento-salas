package br.com.foursys.agendamento_salas.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

@RestController
public class AuthSessionController {
    private final String mode;
    public AuthSessionController(@Value("${app.auth.mode:local}") String mode) {
        if (!mode.equals("local") && !mode.equals("entra")) throw new IllegalArgumentException("APP_AUTH_MODE inválido");
        this.mode = mode;
    }
    @GetMapping("/auth/config")
    public Map<String, String> config() { return Map.of("mode", mode); }

    @GetMapping("/auth/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return token == null ? Map.of() : Map.of("token", token.getToken(), "headerName", token.getHeaderName());
    }
}
