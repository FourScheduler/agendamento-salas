package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.port.out.CalendarProvider;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.UsuarioDiretorio;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Consulta de perfis básicos da organização, sempre com o token delegado guardado no servidor. */
@RestController
@RequestMapping("/api/agendamento/participantes")
public class ParticipantesController {
    private final CalendarProvider graph;

    public ParticipantesController(CalendarProvider graph) {

        this.graph = graph;
    }

    @GetMapping
    public List<UsuarioDiretorio> buscar(@RequestParam String termo, Authentication usuario) {
        return graph.buscarUsuarios(usuario, termo);
    }
}
