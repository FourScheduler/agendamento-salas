package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.dto.response.OcupacaoSalaResponse;
import br.com.foursys.agendamento_salas.dto.response.SalaResponse;
import br.com.foursys.agendamento_salas.service.SalaService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

@RestController
@RequestMapping("/api/salas")
public class SalaController {
    private final SalaService salas;

    public SalaController(SalaService salas) {
        this.salas = salas;
    }

    @GetMapping("/{id}")
    public ResponseEntity<SalaResponse> buscarPorId(@PathVariable Long id) {
        return ResponseEntity.ok(salas.buscarSalaDoCatalogo(id));
    }

    @GetMapping("disponiveis")
    public ResponseEntity<List<SalaResponse>> buscarDisponiveis(
            @RequestParam LocalDate data,
            @RequestParam LocalTime horaInicio,
            @RequestParam(required = false) LocalTime horaFim,
            @RequestParam int qntdPessoas,
            Authentication authentication) {
        return ResponseEntity.ok(salas.buscarSalasDisponiveisMicrosoft(
                authentication, data, horaInicio, horaFim, qntdPessoas));
    }

    @GetMapping("ocupacoes")
    public ResponseEntity<List<OcupacaoSalaResponse>> buscarOcupacoes(
            @RequestParam LocalDate data, Authentication authentication) {
        return ResponseEntity.ok(salas.buscarOcupacoesMicrosoft(authentication, data));
    }
}
