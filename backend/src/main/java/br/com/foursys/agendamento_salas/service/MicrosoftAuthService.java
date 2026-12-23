package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.port.out.UsuarioRepositoryPort;
import br.com.foursys.agendamento_salas.security.CustomUserDetails;
import br.com.foursys.agendamento_salas.security.JwtService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Troca a identidade Microsoft validada (tid + oid) pelo token da aplicação. */
@Service
public class MicrosoftAuthService {

    private final UsuarioRepositoryPort usuarioRepositoryPort;
    private final JwtService jwtService;

    public MicrosoftAuthService(UsuarioRepositoryPort usuarioRepositoryPort, JwtService jwtService) {
        this.usuarioRepositoryPort = usuarioRepositoryPort;
        this.jwtService = jwtService;
    }

    /** Vazio quando nenhum usuário cadastrado está vinculado a essa identidade. */
    @Transactional(readOnly = true)
    public Optional<String> gerarToken(String tenantId, String objectId) {
        return usuarioRepositoryPort.buscarPorIdentidadeMicrosoft(tenantId, objectId)
                .map(usuario -> jwtService.generateToken(new CustomUserDetails(usuario)));
    }
}
