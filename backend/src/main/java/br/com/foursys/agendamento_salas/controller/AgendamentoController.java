package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.dto.request.CriarAgendamentoRequest;
import br.com.foursys.agendamento_salas.dto.response.ConfirmacaoReservaResponse;
import br.com.foursys.agendamento_salas.dto.response.ReservaResponse;
import br.com.foursys.agendamento_salas.enums.StatusAgendamento;
import br.com.foursys.agendamento_salas.service.ReservaMicrosoftService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** Reservas no calendário corporativo; o id do evento é texto opaco. */
@RestController
@RequestMapping("/api/agendamento")
public class AgendamentoController {
    private final ReservaMicrosoftService reservas;

    public AgendamentoController(ReservaMicrosoftService reservas) {
        this.reservas = reservas;
    }

    @PostMapping
    public ResponseEntity<ConfirmacaoReservaResponse> criar(
            @Valid @RequestBody CriarAgendamentoRequest pedido, Authentication autenticacao) {
        return ResponseEntity.status(HttpStatus.CREATED).body(reservas.criar(autenticacao, pedido));
    }

    @GetMapping("/busca")
    public ResponseEntity<List<ReservaResponse>> buscaAgendamentos(
            @RequestParam(defaultValue = "false") boolean todosUsuarios, Authentication autenticacao) {
        return ResponseEntity.ok(reservas.listar(autenticacao, null, null, null, todosUsuarios));
    }

    @GetMapping("/busca/filtro")
    public ResponseEntity<List<ReservaResponse>> buscaFiltrada(
            @RequestParam(required = false) LocalDate dataInicio,
            @RequestParam(required = false) LocalDate dataFinal,
            @RequestParam(required = false) StatusAgendamento statusAgendamento,
            @RequestParam(defaultValue = "false") boolean todosUsuarios,
            Authentication autenticacao) {
        return ResponseEntity.ok(reservas.listar(
                autenticacao, dataInicio, dataFinal, statusAgendamento, todosUsuarios));
    }

    @DeleteMapping("/cancelar/{id}")
    public ResponseEntity<Void> cancelarAgendamento(@PathVariable String id, Authentication autenticacao) {
        reservas.cancelar(autenticacao, id);
        return ResponseEntity.ok().build();
    }
}
