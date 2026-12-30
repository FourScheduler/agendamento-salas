package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.dto.request.CriarAgendamentoRequest;
import br.com.foursys.agendamento_salas.dto.response.ConfirmacaoReservaResponse;
import br.com.foursys.agendamento_salas.dto.response.ReservaResponse;
import br.com.foursys.agendamento_salas.enums.StatusAgendamento;
import br.com.foursys.agendamento_salas.service.ReservaMicrosoftService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class AgendamentoControllerTests {
    private ReservaMicrosoftService reservas;
    private AgendamentoController controller;
    private Authentication authentication;

    @BeforeEach
    void configurar() {
        reservas = mock(ReservaMicrosoftService.class);
        authentication = mock(Authentication.class);
        controller = new AgendamentoController(reservas);
    }

    @Test
    void criaReservaMicrosoftERetorna201() {
        CriarAgendamentoRequest pedido = new CriarAgendamentoRequest(
                List.of(new CriarAgendamentoRequest.SalaRef(12L)), LocalDate.now().plusDays(1),
                LocalTime.of(9, 0), LocalTime.of(10, 0), 2, null, "Reunião");
        ConfirmacaoReservaResponse confirmacao = mock(ConfirmacaoReservaResponse.class);
        when(reservas.criar(authentication, pedido)).thenReturn(confirmacao);
        var resposta = controller.criar(pedido, authentication);
        assertEquals(201, resposta.getStatusCode().value());
        assertEquals(confirmacao, resposta.getBody());
        verify(reservas).criar(authentication, pedido);
    }

    @Test
    void listaSomenteReservasDoCalendario() {
        List<ReservaResponse> resultado = List.of(mock(ReservaResponse.class));
        when(reservas.listar(authentication, null, null, null, false)).thenReturn(resultado);
        assertEquals(resultado, controller.buscaAgendamentos(false, authentication).getBody());
        verify(reservas).listar(authentication, null, null, null, false);
    }

    @Test
    void repassaFiltrosEIdentidadeMicrosoft() {
        LocalDate inicio = LocalDate.now();
        LocalDate fim = inicio.plusDays(7);
        controller.buscaFiltrada(inicio, fim, StatusAgendamento.CONFIRMADO, false, authentication);
        verify(reservas).listar(authentication, inicio, fim, StatusAgendamento.CONFIRMADO, false);
    }

    @Test
    void cancelaPeloIdOpacoDoEvento() {
        assertEquals(200, controller.cancelarAgendamento("evento-opaco", authentication).getStatusCode().value());
        verify(reservas).cancelar(authentication, "evento-opaco");
    }
}
