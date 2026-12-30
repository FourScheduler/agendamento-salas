package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.dto.request.CriarAgendamentoRequest;
import br.com.foursys.agendamento_salas.dto.response.AgendamentoResponse;
import br.com.foursys.agendamento_salas.dto.response.ConfimacaoAgendamentoResponse;
import br.com.foursys.agendamento_salas.dto.response.SalaResponse;
import br.com.foursys.agendamento_salas.enums.StatusAgendamento;
import br.com.foursys.agendamento_salas.security.AuthenticatedUser;
import br.com.foursys.agendamento_salas.security.SecurityUtils;
import br.com.foursys.agendamento_salas.service.AgendamentoService;
import br.com.foursys.agendamento_salas.service.ReservaMicrosoftService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("AgendamentoController - Fluxo de agendamentos")
class AgendamentoControllerTests {

    private AgendamentoService agendamentoService;
    private ReservaMicrosoftService reservaMicrosoftService;

    private SecurityUtils securityUtils;
    private AgendamentoController agendamentoController;

    @BeforeEach
    void setUp() {
        agendamentoService = mock(AgendamentoService.class);
        securityUtils = mock(SecurityUtils.class);
        reservaMicrosoftService = mock(ReservaMicrosoftService.class);
        agendamentoController = new AgendamentoController(agendamentoService, reservaMicrosoftService, securityUtils);

    }

    @Test
    @DisplayName("Deve criar agendamento e retornar a confirmação com status 201")
    void deveCriarAgendamentoRetornandoStatus201EConfirmacaoDoNovoFluxo() {
        when(securityUtils.get()).thenReturn(new AuthenticatedUser(42L, "usuario@email.com"));

        CriarAgendamentoRequest request = new CriarAgendamentoRequest(
                List.of(
                        new CriarAgendamentoRequest.SalaRef(12L),
                        new CriarAgendamentoRequest.SalaRef(13L)
                ),
                LocalDate.now().with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY)),
                LocalTime.of(9, 0),
                LocalTime.of(10, 0),
                4,
                null,
                "Reunião de alinhamento"
        );

        SalaResponse salaResponse = SalaResponse.builder()
                .id(12L)
                .nome("Sala Focus")
                .capacidade(8)
                .disponivel(true)
                .build();
        SalaResponse segundaSalaResponse = SalaResponse.builder()
                .id(13L)
                .nome("Sala 02")
                .capacidade(4)
                .disponivel(true)
                .build();

        ConfimacaoAgendamentoResponse expected = ConfimacaoAgendamentoResponse.builder()
                .id(99L)
                .sala(salaResponse)
                .inicio(LocalTime.of(9, 0))
                .fim(LocalTime.of(10, 0))
                .status(StatusAgendamento.CONFIRMADO)
                .solicitante(null)
                .agendamentos(List.of(
                        new ConfimacaoAgendamentoResponse.AgendamentoCriado(99L, salaResponse),
                        new ConfimacaoAgendamentoResponse.AgendamentoCriado(100L, segundaSalaResponse)
                ))
                .build();

        when(agendamentoService.criar(request, 42L)).thenReturn(expected);

        var response = agendamentoController.criar(request, null);


        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals(expected, response.getBody());
        verify(agendamentoService).criar(request, 42L);
    }

    @Test
    @DisplayName("Deve retornar os agendamentos do usuário autenticado")
    void deveRetornarAgendamentosDoUsuarioAutenticado() {
        when(securityUtils.get()).thenReturn(new AuthenticatedUser(42L, "usuario@email.com"));
        List<AgendamentoResponse> expected = List.of(agendamentoResponse());
        when(agendamentoService.buscaAgendamentos(42L, false)).thenReturn(expected);

        var response = agendamentoController.buscaAgendamentos(false, null);


        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(expected, response.getBody());
        verify(agendamentoService).buscaAgendamentos(42L, false);
    }

    @Test
    @DisplayName("Deve retornar todos os agendamentos pela consulta administrativa")
    void deveRetornarTodosAgendamentos() {
        when(securityUtils.get()).thenReturn(new AuthenticatedUser(7L, "admin@email.com"));
        List<AgendamentoResponse> expected = List.of(agendamentoResponse());
        when(agendamentoService.buscaAgendamentos(7L, true)).thenReturn(expected);

        var response = agendamentoController.buscaAgendamentos(true, null);


        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(expected, response.getBody());
        verify(agendamentoService).buscaAgendamentos(7L, true);
    }

    @Test
    @DisplayName("Deve encaminhar os critérios da busca filtrada e usuário autenticado")
    void deveBuscarAgendamentosComFiltros() {
        when(securityUtils.get()).thenReturn(new AuthenticatedUser(42L, "usuario@email.com"));
        LocalDate dataInicio = LocalDate.now();
        LocalDate dataFinal = dataInicio.plusDays(7);
        List<AgendamentoResponse> expected = List.of(agendamentoResponse());
        when(agendamentoService.buscaFiltrada(
                42L, dataInicio, dataFinal, StatusAgendamento.CONFIRMADO, false
        )).thenReturn(expected);

        var response = agendamentoController.buscaFiltrada(
                dataInicio, dataFinal, StatusAgendamento.CONFIRMADO, false, null
        );

        assertEquals(HttpStatus.OK, response.getStatusCode());

        assertEquals(expected, response.getBody());
        verify(agendamentoService).buscaFiltrada(
                42L, dataInicio, dataFinal, StatusAgendamento.CONFIRMADO, false
        );
    }

    @Test
    @DisplayName("Deve encaminhar o cancelamento para o serviço com o usuário autenticado")
    void deveEncaminharCancelamentoParaOServico() {
        when(securityUtils.get()).thenReturn(new AuthenticatedUser(42L, "usuario@email.com"));

        var response = agendamentoController.cancelarAgendamento("15", null);


        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(agendamentoService).cancelarAgendamento(15L, 42L);
    }

    private AgendamentoResponse agendamentoResponse() {
        SalaResponse sala = SalaResponse.builder()
                .id(12L)
                .nome("Sala Focus")
                .capacidade(8)
                .disponivel(true)
                .build();

        return new AgendamentoResponse(
                1L,
                sala,
                LocalDate.now().with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY)),
                LocalDateTime.now(),
                LocalTime.of(9, 0),
                LocalTime.of(10, 0),
                4,
                "Reunião de alinhamento",
                null,
                StatusAgendamento.CONFIRMADO
        );
    }
}
