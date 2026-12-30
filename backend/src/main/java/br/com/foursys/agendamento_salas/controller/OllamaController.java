package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.dto.response.InterpretarAgendamentoResponse;
import br.com.foursys.agendamento_salas.service.OllamaService;
import br.com.foursys.agendamento_salas.service.OrquestradorAgendamentoService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ollama")
public class OllamaController {

    private final OllamaService ollamaService;
    private final OrquestradorAgendamentoService orquestradorAgendamentoService;

    public OllamaController(
            OllamaService ollamaService,
            OrquestradorAgendamentoService orquestradorAgendamentoService
    ) {
        this.ollamaService = ollamaService;
        this.orquestradorAgendamentoService = orquestradorAgendamentoService;
    }

    @GetMapping("{conversaId}/interpretar")
    public InterpretarAgendamentoResponse interpretar(
            @PathVariable Long conversaId,
            @RequestParam String mensagem,
            Authentication authentication
    ) {
        var conversa = orquestradorAgendamentoService.buscarConversaDoUsuario(conversaId, authentication);

        return ollamaService.interpretarAgendamento(
                mensagem,
                conversa.getDataAgendamento(),
                conversa.getHoraInicio(),
                conversa.getHoraFim(),
                conversa.getQntdPessoas(),
                conversa.getLocalizacao()
        );
    }
}
