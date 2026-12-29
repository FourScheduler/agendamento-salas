package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.security.JwtService;
import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import org.springframework.stereotype.Service;


/** Troca a identidade Microsoft validada (tid + oid) pelo token da aplicação. */
@Service
public class MicrosoftAuthService {

    private final JwtService jwtService;

    public MicrosoftAuthService(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    public String gerarToken(String tenantId, String objectId, String email, String nome, boolean admin) {
        return jwtService.generateMicrosoftToken(new MicrosoftPrincipal(tenantId, objectId, email, nome, admin));
    }

}
