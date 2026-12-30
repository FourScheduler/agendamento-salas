package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.dto.request.CriarAgendamentoRequest;
import br.com.foursys.agendamento_salas.dto.response.AgendamentoResponse;
import br.com.foursys.agendamento_salas.dto.response.ConfimacaoAgendamentoResponse;
import br.com.foursys.agendamento_salas.dto.response.ConfirmacaoReservaResponse;
import br.com.foursys.agendamento_salas.enums.StatusAgendamento;
import br.com.foursys.agendamento_salas.exception.AgendamentoInexistenteException;
import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import br.com.foursys.agendamento_salas.security.SecurityUtils;
import br.com.foursys.agendamento_salas.service.AgendamentoService;
import br.com.foursys.agendamento_salas.service.ReservaMicrosoftService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/**
 * Reservas. Login Microsoft: o calendário corporativo (Exchange via Graph) é a fonte da verdade e o
 * {@code id} da reserva é um texto opaco. Login local (legado, até a retirada do banco): o fluxo
 * antigo, com id numérico.
 */
@RestController
@RequestMapping("/api/agendamento")
public class AgendamentoController {

    private static final Logger log = LoggerFactory.getLogger(AgendamentoController.class);

    private final AgendamentoService agendamentoService;
    private final ReservaMicrosoftService reservaMicrosoftService;
    private final SecurityUtils securityUtils;

    public AgendamentoController(
            AgendamentoService agendamentoService,
            ReservaMicrosoftService reservaMicrosoftService,
            SecurityUtils securityUtils
    ) {
        this.agendamentoService = agendamentoService;
        this.reservaMicrosoftService = reservaMicrosoftService;
        this.securityUtils = securityUtils;
    }

    @PostMapping
    public ResponseEntity<?> criar(
            @Valid @RequestBody CriarAgendamentoRequest agendamentoRequest,
            Authentication authentication
    ) {
        if (ehMicrosoft(authentication)) {
            ConfirmacaoReservaResponse reserva = reservaMicrosoftService.criar(authentication, agendamentoRequest);
            log.info("Reserva Microsoft criada. id={}, status={}", reserva.id(), reserva.status());
            return ResponseEntity.status(HttpStatus.CREATED).body(reserva);
        }

        Long usuarioAutenticado = securityUtils.get().id();
        List<Long> salaIds = agendamentoRequest.salaId()
                .stream()
                .map(CriarAgendamentoRequest.SalaRef::id)
                .toList();


        log.info(
                "Recebida criacao de agendamento. usuarioId={}, salasId={}, data={}, inicio={}, fim={}, pessoas={}",
                usuarioAutenticado,
                salaIds,
                agendamentoRequest.data(),
                agendamentoRequest.horaInicio(),
                agendamentoRequest.horaFim(),
                agendamentoRequest.qntdPessoas()
        );

        ConfimacaoAgendamentoResponse response = agendamentoService.criar(agendamentoRequest, usuarioAutenticado);
        log.info(
                "Agendamento criado com sucesso. agendamentos={}, usuarioId={}, salasId={}, status={}",
                response.agendamentos().stream()
                        .map(ConfimacaoAgendamentoResponse.AgendamentoCriado::id)
                        .toList(),
                usuarioAutenticado,
                salaIds,
                response.status()
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    /** Busca em GET com query params: navegadores não enviam corpo em GET. */
    @GetMapping("/busca")
    public ResponseEntity<?> buscaAgendamentos(
            @RequestParam(defaultValue = "false") boolean todosUsuarios,
            Authentication authentication
    ) {
        if (ehMicrosoft(authentication)) {
            return ResponseEntity.ok(reservaMicrosoftService.listar(
                    authentication, null, null, null, todosUsuarios));
        }

        Long usuarioAutenticado = securityUtils.get().id();

        List<AgendamentoResponse> listaAgendamentos = agendamentoService
                .buscaAgendamentos(usuarioAutenticado, todosUsuarios);

        return ResponseEntity
                .status(HttpStatus.OK)
                .body(listaAgendamentos);
    }

    @GetMapping("/busca/filtro")
    public ResponseEntity<?> buscaFiltrada(
            @RequestParam(required = false) LocalDate dataInicio,
            @RequestParam(required = false) LocalDate dataFinal,
            @RequestParam(required = false) StatusAgendamento statusAgendamento,
            @RequestParam(defaultValue = "false") boolean todosUsuarios,
            Authentication authentication
    ) {
        if (ehMicrosoft(authentication)) {
            return ResponseEntity.ok(reservaMicrosoftService.listar(
                    authentication, dataInicio, dataFinal, statusAgendamento, todosUsuarios));
        }

        Long usuarioAutenticado = securityUtils.get().id();

        List<AgendamentoResponse> listaAgendamentosFiltrado = agendamentoService.buscaFiltrada(
                usuarioAutenticado, dataInicio,
                dataFinal, statusAgendamento,
                todosUsuarios);

        return ResponseEntity
                .status(HttpStatus.OK)
                .body(listaAgendamentosFiltrado);
    }

    /** O id é texto: opaco para o Exchange (login Microsoft) e numérico no fluxo local legado. */
    @DeleteMapping("/cancelar/{id}")
    public ResponseEntity<Void> cancelarAgendamento(
            @PathVariable String id,
            Authentication authentication
    ) {
        if (ehMicrosoft(authentication)) {
            reservaMicrosoftService.cancelar(authentication, id);
            return ResponseEntity.ok().build();
        }

        Long idLocal;
        try {
            idLocal = Long.valueOf(id);
        } catch (NumberFormatException ex) {
            throw new AgendamentoInexistenteException();
        }
        Long usuarioAutenticado = securityUtils.get().id();

        agendamentoService.cancelarAgendamento(idLocal, usuarioAutenticado);

        return ResponseEntity
                .status(HttpStatus.OK)
                .build();
    }

    private boolean ehMicrosoft(Authentication authentication) {
        return authentication != null && authentication.getPrincipal() instanceof MicrosoftPrincipal;
    }
}
