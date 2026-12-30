package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.config.CorsConfig;
import br.com.foursys.agendamento_salas.config.SecurityConfig;
import br.com.foursys.agendamento_salas.dto.response.OcupacaoSalaResponse;
import br.com.foursys.agendamento_salas.dto.response.SalaResponse;
import br.com.foursys.agendamento_salas.exception.SalaInexistenteException;
import br.com.foursys.agendamento_salas.exception.ValidacaoBuscaException;
import br.com.foursys.agendamento_salas.security.JwtService;
import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import br.com.foursys.agendamento_salas.service.SalaService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SalaController.class)
@Import({SecurityConfig.class, CorsConfig.class})
class SalaControllerTests {
    private static final String PROXIMA_SEGUNDA = LocalDate.now()
            .with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY)).toString();

    @Autowired private MockMvc mvc;
    @MockitoBean private SalaService salas;
    @MockitoBean private JwtService jwtService;

    @Test
    void exigeTokenParaConsultarSalas() throws Exception {
        mvc.perform(get("/api/salas/disponiveis").param("data", PROXIMA_SEGUNDA)
                .param("horaInicio", "14:00").param("horaFim", "15:00").param("qntdPessoas", "1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/salas/ocupacoes").param("data", PROXIMA_SEGUNDA))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/salas/12")).andExpect(status().isUnauthorized());
        verifyNoInteractions(salas);
    }

    @Test
    void listaDisponibilidadeMicrosoft() throws Exception {
        Authentication auth = microsoft(false);
        when(salas.buscarSalasDisponiveisMicrosoft(any(Authentication.class), any(LocalDate.class),
                eq(LocalTime.of(14, 0)), eq(LocalTime.of(15, 0)), eq(2)))
                .thenReturn(List.of(new SalaResponse(3L, "Sala 03", true, 5, "Tamboré", false)));
        mvc.perform(get("/api/salas/disponiveis").with(authentication(auth))
                .param("data", PROXIMA_SEGUNDA).param("horaInicio", "14:00")
                .param("horaFim", "15:00").param("qntdPessoas", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(3));
        verify(salas).buscarSalasDisponiveisMicrosoft(eq(auth), any(LocalDate.class),
                eq(LocalTime.of(14, 0)), eq(LocalTime.of(15, 0)), eq(2));
    }

    @Test
    void listaOcupacoesEBuscaSalaNoCatalogo() throws Exception {
        Authentication auth = microsoft(true);
        when(salas.buscarOcupacoesMicrosoft(any(Authentication.class), any(LocalDate.class)))
                .thenReturn(List.of(new OcupacaoSalaResponse(3L, LocalTime.of(9, 0), LocalTime.of(10, 0))));
        when(salas.buscarSalaDoCatalogo(10L))
                .thenReturn(new SalaResponse(10L, "Reunião Diretoria", true, 4, "Tamboré", true));
        mvc.perform(get("/api/salas/ocupacoes").with(authentication(auth)).param("data", PROXIMA_SEGUNDA))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].salaId").value(3));
        mvc.perform(get("/api/salas/10").with(authentication(auth)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.restrito").value(true));
    }

    @Test
    void rejeitaDataInvalidaDoServicoMicrosoft() throws Exception {
        when(salas.buscarSalasDisponiveisMicrosoft(any(Authentication.class), any(LocalDate.class),
                any(LocalTime.class), any(LocalTime.class), eq(2)))
                .thenThrow(new ValidacaoBuscaException("Data inválida"));
        mvc.perform(get("/api/salas/disponiveis").with(authentication(microsoft(false)))
                .param("data", PROXIMA_SEGUNDA).param("horaInicio", "14:00")
                .param("horaFim", "15:00").param("qntdPessoas", "2"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void salaForaDoCatalogoRetorna404() throws Exception {
        when(salas.buscarSalaDoCatalogo(99L)).thenThrow(new SalaInexistenteException());
        mvc.perform(get("/api/salas/99").with(authentication(microsoft(false))))
                .andExpect(status().isNotFound());
    }

    private static Authentication microsoft(boolean admin) {
        MicrosoftPrincipal principal = new MicrosoftPrincipal("tenant-1", "objeto-1", "ana@foursys.com.br", "Ana", admin);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.authorities());
    }
}
