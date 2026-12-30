package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.dto.request.EnviarMensagemRequest;
import br.com.foursys.agendamento_salas.dto.request.SelecionarSalaRequest;
import br.com.foursys.agendamento_salas.dto.response.IniciarConversaResponse;
import br.com.foursys.agendamento_salas.dto.response.OrquestradorAgendamentoResponse;
import br.com.foursys.agendamento_salas.service.OrquestradorAgendamentoService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Assistente de reservas. A conversa pertence a quem a iniciou (login Microsoft ou local). */
@RestController
@RequestMapping("/api/agendamento/conversas")
public class AgendamentoConversaController {

    private static final Logger log = LoggerFactory.getLogger(AgendamentoConversaController.class);

    private final OrquestradorAgendamentoService orquestradorAgendamentoService;

    public AgendamentoConversaController(OrquestradorAgendamentoService orquestradorAgendamentoService) {
        this.orquestradorAgendamentoService = orquestradorAgendamentoService;
    }

    @PostMapping
    public ResponseEntity<IniciarConversaResponse> iniciarConversa(Authentication authentication) {
        IniciarConversaResponse response = orquestradorAgendamentoService.iniciarConversa(authentication);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @PostMapping("/mensagens")
    public ResponseEntity<OrquestradorAgendamentoResponse> processarMensagem(
            @Valid @RequestBody EnviarMensagemRequest request,
            Authentication authentication) {

        OrquestradorAgendamentoResponse response = orquestradorAgendamentoService.processarMensagem(
                request.conversaId(),
                request.mensagem(),
                authentication
        );

        return ResponseEntity
                .status(HttpStatus.OK)
                .body(response);
    }

    @PatchMapping("/{conversaId}/selecionar")
    public ResponseEntity<OrquestradorAgendamentoResponse> selecionarSala(
            @PathVariable Long conversaId,
            @Valid @RequestBody SelecionarSalaRequest request,
            Authentication authentication
    ) {
        OrquestradorAgendamentoResponse response = orquestradorAgendamentoService.selecionarSala(
                conversaId,
                request,
                authentication
        );

        return ResponseEntity
                .status(HttpStatus.OK)
                .body(response);
    }

    @PostMapping("/{conversaId}/confirmar")
    public ResponseEntity<OrquestradorAgendamentoResponse> confirmarAgendamento(
            @PathVariable Long conversaId,
            Authentication authentication
    ) {
        log.info("Recebida confirmacao pelo assistente. conversaId={}", conversaId);

        OrquestradorAgendamentoResponse response = orquestradorAgendamentoService.confirmarAgendamento(
                conversaId,
                authentication
        );
        log.info("Confirmacao pelo assistente concluida. conversaId={}, estado={}", conversaId, response.estado());

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }
}
