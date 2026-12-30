package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.dto.request.EnviarMensagemRequest;
import br.com.foursys.agendamento_salas.dto.request.SelecionarSalaRequest;
import br.com.foursys.agendamento_salas.dto.response.IniciarConversaResponse;
import br.com.foursys.agendamento_salas.dto.response.OrquestradorAgendamentoResponse;
import br.com.foursys.agendamento_salas.service.OrquestradorAgendamentoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgendamentoConversaControllerTest {

    private OrquestradorAgendamentoService orquestrador;
    private Authentication authentication;
    private AgendamentoConversaController controller;

    @BeforeEach
    void setUp() {
        orquestrador = mock(OrquestradorAgendamentoService.class);
        authentication = mock(Authentication.class);
        controller = new AgendamentoConversaController(orquestrador);
    }

    @Test
    void deveIniciarConversaComSucesso() {
        IniciarConversaResponse response = mock(IniciarConversaResponse.class);
        when(orquestrador.iniciarConversa(authentication)).thenReturn(response);

        ResponseEntity<IniciarConversaResponse> resultado = controller.iniciarConversa(authentication);

        assertEquals(HttpStatus.CREATED, resultado.getStatusCode());
        assertSame(response, resultado.getBody());
        verify(orquestrador).iniciarConversa(authentication);
    }

    @Test
    void deveProcessarMensagemComAAutenticacaoDoUsuario() {
        EnviarMensagemRequest request = mock(EnviarMensagemRequest.class);
        OrquestradorAgendamentoResponse response = mock(OrquestradorAgendamentoResponse.class);
        when(request.conversaId()).thenReturn(1L);
        when(request.mensagem()).thenReturn("Quero reservar uma sala amanhã às 14h");
        when(orquestrador.processarMensagem(1L, "Quero reservar uma sala amanhã às 14h", authentication))
                .thenReturn(response);

        ResponseEntity<OrquestradorAgendamentoResponse> resultado =
                controller.processarMensagem(request, authentication);

        assertEquals(HttpStatus.OK, resultado.getStatusCode());
        assertSame(response, resultado.getBody());
    }

    @Test
    void deveSelecionarSalaComAAutenticacaoDoUsuario() {
        SelecionarSalaRequest request = new SelecionarSalaRequest(5L);
        OrquestradorAgendamentoResponse response = mock(OrquestradorAgendamentoResponse.class);
        when(orquestrador.selecionarSala(1L, request, authentication)).thenReturn(response);

        ResponseEntity<OrquestradorAgendamentoResponse> resultado =
                controller.selecionarSala(1L, request, authentication);

        assertEquals(HttpStatus.OK, resultado.getStatusCode());
        assertSame(response, resultado.getBody());
    }

    @Test
    void deveConfirmarAgendamentoComAAutenticacaoDoUsuario() {
        OrquestradorAgendamentoResponse response = mock(OrquestradorAgendamentoResponse.class);
        when(orquestrador.confirmarAgendamento(1L, authentication)).thenReturn(response);

        ResponseEntity<OrquestradorAgendamentoResponse> resultado =
                controller.confirmarAgendamento(1L, authentication);

        assertEquals(HttpStatus.CREATED, resultado.getStatusCode());
        assertSame(response, resultado.getBody());
    }
}
