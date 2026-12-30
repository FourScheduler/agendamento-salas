package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties;
import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties.SalaCatalogo;
import br.com.foursys.agendamento_salas.dto.request.CriarAgendamentoRequest;
import br.com.foursys.agendamento_salas.dto.request.CriarAgendamentoRequest.SalaRef;
import br.com.foursys.agendamento_salas.dto.response.ConfirmacaoReservaResponse;
import br.com.foursys.agendamento_salas.dto.response.ReservaResponse;
import br.com.foursys.agendamento_salas.enums.StatusAgendamento;
import br.com.foursys.agendamento_salas.exception.AgendamentoInexistenteException;
import br.com.foursys.agendamento_salas.exception.CapacidadeNaoSuportadaException;
import br.com.foursys.agendamento_salas.exception.SalaIndisponivelException;
import br.com.foursys.agendamento_salas.exception.UsuarioSemPermissaoException;
import br.com.foursys.agendamento_salas.exception.ValidacaoBuscaException;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.AgendaCaixa;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Evento;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Situacao;
import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import br.com.foursys.agendamento_salas.security.Solicitante;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.client.HttpClientErrorException;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Reservas pelo Graph. O calendário é simulado; o adaptador HTTP tem testes próprios. */
class ReservaMicrosoftServiceTest {

    private static final LocalDate DATA = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY));
    private static final LocalDateTime INICIO = DATA.atTime(9, 0);
    private static final LocalDateTime FIM = DATA.atTime(10, 0);
    private static final String SALA_01 = "sala_01@foursys.com.br";
    private static final String SALA_FOCUS = "sala_focus@foursys.com.br";
    private static final String DIRETORIA = "reuniao_sociosdiretoria@foursys.com.br";

    private final CalendarProvider calendario = mock(CalendarProvider.class);
    private final SalaService salaService = mock(SalaService.class);
    private final List<Duration> pausas = new ArrayList<>();
    private ReservaMicrosoftService service;

    @BeforeEach
    void setUp() {
        CatalogoSalas catalogo = new CatalogoSalas(new CatalogoSalasProperties(List.of(
                sala(1L, "Sala 01", SALA_01, 5, false),
                sala(4L, "Sala Focus", SALA_FOCUS, 2, false),
                sala(10L, "Reunião Diretoria", DIRETORIA, 4, true),
                sala(20L, "Sala Sem Caixa", null, null, false))));
        service = new ReservaMicrosoftService(calendario, catalogo, salaService, 3, Duration.ofMillis(10), pausas::add);
    }

    // ---------------------------------------------------------------- criar

    @Test
    void criaOEventoQuandoASalaAceitaEConfirmaAReserva() {
        livres(SALA_01);
        when(calendario.criarEvento(any(), eq(List.of(SALA_01)), eq(List.of()), eq("Alinhamento"),
                eq(INICIO), eq(FIM), anyString())).thenReturn(Map.of("id", "evt-1"));
        when(calendario.consultarEvento(any(), eq("evt-1"))).thenReturn(
                eventoJson("evt-1", false, convidado(SALA_01, "resource", "accepted")));

        ConfirmacaoReservaResponse resposta = service.criar(usuario(false), pedido(List.of(1L), 3, 9, 10, "Alinhamento"));

        assertThat(resposta.id()).isEqualTo("evt-1");
        assertThat(resposta.status()).isEqualTo(StatusAgendamento.CONFIRMADO);
        assertThat(resposta.sala().nome()).isEqualTo("Sala 01");
        assertThat(resposta.inicio()).isEqualTo(LocalTime.of(9, 0));
        assertThat(resposta.solicitante().email()).isEqualTo("ana@foursys.com.br");
        assertThat(resposta.agendamentos()).extracting(ConfirmacaoReservaResponse.ReservaCriada::id)
                .containsExactly("evt-1");
        verify(salaService).invalidarCacheDeDisponibilidade();
        assertThat(pausas).isEmpty();
    }

    @Test
    void enviaConvidadosUnicosAoGraphSemAlterarAQuantidadeDePessoas() {
        livres(SALA_01);
        when(calendario.criarEvento(any(), anyList(), anyList(), anyString(), any(), any(), anyString()))
                .thenReturn(Map.of("id", "evt-1"));
        when(calendario.consultarEvento(any(), eq("evt-1"))).thenReturn(
                eventoJson("evt-1", false, convidado(SALA_01, "resource", "accepted")));
        CriarAgendamentoRequest pedido = new CriarAgendamentoRequest(
                List.of(new SalaRef(1L)), DATA, LocalTime.of(9, 0), LocalTime.of(10, 0),
                3, null, "Reunião de equipe", List.of("Bruno@foursys.com.br", "bruno@foursys.com.br", "bia@foursys.com.br"));

        service.criar(usuario(false), pedido);

        verify(calendario).criarEvento(any(), eq(List.of(SALA_01)),
                eq(List.of("Bruno@foursys.com.br", "bia@foursys.com.br")),
                eq("Reunião de equipe"), eq(INICIO), eq(FIM), anyString());
    }

    @Test
    void rejeitaOrganizadorSalaEnderecoInvalidoEExcessoDeConvidados() {
        List<List<String>> casos = List.of(
                List.of("ANA@foursys.com.br"),
                List.of(SALA_01),
                List.of("sem-email"),
                java.util.stream.IntStream.range(0, 31)
                        .mapToObj(i -> "pessoa" + i + "@foursys.com.br").toList());
        for (List<String> convidados : casos) {
            CriarAgendamentoRequest pedido = new CriarAgendamentoRequest(
                    List.of(new SalaRef(1L)), DATA, LocalTime.of(9, 0), LocalTime.of(10, 0),
                    3, null, "Reunião", convidados);
            assertThatThrownBy(() -> service.criar(usuario(false), pedido))
                    .isInstanceOf(ValidacaoBuscaException.class);
        }
        verify(calendario, never()).criarEvento(any(), anyList(), anyList(), anyString(), any(), any(), anyString());
    }

    @Test
    void reconsultaADisponibilidadeSemCacheAntesDeCriar() {

        livres(SALA_01);
        when(calendario.criarEvento(any(), anyList(), anyList(), anyString(), any(), any(), anyString()))
                .thenReturn(Map.of("id", "evt-1"));
        when(calendario.consultarEvento(any(), anyString())).thenReturn(
                eventoJson("evt-1", false, convidado(SALA_01, "resource", "accepted")));

        service.criar(usuario(false), pedido(List.of(1L), 3, 9, 10, "X"));

        verify(calendario).consultarDisponibilidade(any(), eq(List.of(SALA_01)), eq(INICIO), eq(FIM), anyInt());
    }

    @Test
    void semRespostaDaSalaAPosteriorReservaFicaAguardandoConfirmacao() {
        livres(SALA_01);
        when(calendario.criarEvento(any(), anyList(), anyList(), anyString(), any(), any(), anyString()))
                .thenReturn(Map.of("id", "evt-1"));
        when(calendario.consultarEvento(any(), eq("evt-1"))).thenReturn(
                eventoJson("evt-1", false, convidado(SALA_01, "resource", "none")));

        ConfirmacaoReservaResponse resposta = service.criar(usuario(false), pedido(List.of(1L), 3, 9, 10, "X"));

        assertThat(resposta.status()).isEqualTo(StatusAgendamento.AGUARDANDO_CONFIRMACAO);
        verify(calendario, org.mockito.Mockito.times(3)).consultarEvento(any(), eq("evt-1"));
        assertThat(pausas).hasSize(2);
        verify(calendario, never()).cancelarEvento(any(), anyString());
    }

    @Test
    void falhaAoLerARespostaNaoDesfazOEventoEOMantemPendente() {
        livres(SALA_01);
        when(calendario.criarEvento(any(), anyList(), anyList(), anyString(), any(), any(), anyString()))
                .thenReturn(Map.of("id", "evt-1"));
        when(calendario.consultarEvento(any(), anyString()))
                .thenThrow(new br.com.foursys.agendamento_salas.integration.graph.GraphIndisponivelException(
                        "fora do ar", null, null));


        ConfirmacaoReservaResponse resposta = service.criar(usuario(false), pedido(List.of(1L), 3, 9, 10, "X"));

        assertThat(resposta.status()).isEqualTo(StatusAgendamento.AGUARDANDO_CONFIRMACAO);
        verify(calendario, never()).cancelarEvento(any(), anyString());
    }

    @Test
    void salaQueRecusaApagaOEventoEResponde() {
        livres(SALA_01);
        when(calendario.criarEvento(any(), anyList(), anyList(), anyString(), any(), any(), anyString()))
                .thenReturn(Map.of("id", "evt-1"));
        when(calendario.consultarEvento(any(), eq("evt-1"))).thenReturn(
                eventoJson("evt-1", false, convidado(SALA_01, "resource", "declined")));

        assertThatThrownBy(() -> service.criar(usuario(false), pedido(List.of(1L), 3, 9, 10, "X")))
                .isInstanceOf(SalaIndisponivelException.class);

        verify(calendario).cancelarEvento(any(), eq("evt-1"));
        verify(salaService).invalidarCacheDeDisponibilidade();
    }

    @Test
    void salaOcupadaNaReconsultaNaoCriaEvento() {
        when(calendario.consultarDisponibilidade(any(), anyList(), any(), any(), anyInt()))
                .thenReturn(List.of(agenda(SALA_01, Situacao.OCUPADA)));
        when(calendario.listarEventos(any(), any(), any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.criar(usuario(false), pedido(List.of(1L), 3, 9, 10, "X")))
                .isInstanceOf(SalaIndisponivelException.class);

        verify(calendario, never()).criarEvento(any(), anyList(), anyList(), anyString(), any(), any(), anyString());
    }

    @Test
    void disponibilidadeIndeterminadaNuncaValeComoLivre() {
        when(calendario.consultarDisponibilidade(any(), anyList(), any(), any(), anyInt()))
                .thenReturn(List.of(agenda(SALA_01, Situacao.INDETERMINADA)));
        when(calendario.listarEventos(any(), any(), any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.criar(usuario(false), pedido(List.of(1L), 3, 9, 10, "X")))
                .isInstanceOf(SalaIndisponivelException.class);
    }

    @Test
    void repetirOMesmoPedidoDevolveOEventoExistenteSemDuplicar() {
        when(calendario.consultarDisponibilidade(any(), anyList(), any(), any(), anyInt()))
                .thenReturn(List.of(agenda(SALA_01, Situacao.OCUPADA)));
        // A sala está ocupada justamente pelo evento que o próprio usuário criou antes.
        Map<String, Object> existente = eventoJson("evt-1", false, convidado(SALA_01, "resource", "accepted"));
        existente.put("start", Map.of("dateTime", INICIO.toString()));
        existente.put("end", Map.of("dateTime", FIM.toString()));
        when(calendario.listarEventos(any(), any(), any())).thenReturn(List.of(Evento.de(existente)));
        when(calendario.consultarEvento(any(), eq("evt-1"))).thenReturn(existente);

        ConfirmacaoReservaResponse resposta = service.criar(usuario(false), pedido(List.of(1L), 3, 9, 10, "X"));

        assertThat(resposta.id()).isEqualTo("evt-1");
        assertThat(resposta.status()).isEqualTo(StatusAgendamento.CONFIRMADO);
        verify(calendario, never()).criarEvento(any(), anyList(), anyList(), anyString(), any(), any(), anyString());
    }

    @Test
    void naoReutilizaEventoRecusadoDoProprioUsuarioComoReservaConfirmada() {
        when(calendario.consultarDisponibilidade(any(), anyList(), any(), any(), anyInt()))
                .thenReturn(List.of(agenda(SALA_01, Situacao.OCUPADA)));
        Map<String, Object> recusado = eventoJson("evt-1", false,
                convidado(SALA_01, "resource", "declined"));
        when(calendario.listarEventos(any(), any(), any())).thenReturn(List.of(Evento.de(recusado)));

        assertThatThrownBy(() -> service.criar(usuario(false), pedido(List.of(1L), 3, 9, 10, "X")))
                .isInstanceOf(SalaIndisponivelException.class);
        verify(calendario, never()).criarEvento(any(), anyList(), anyList(), anyString(), any(), any(), anyString());
    }

    @Test
    void transactionIdIgualParaOMesmoPedidoEIndependenteDaOrdemDasSalas() {

        Solicitante ana = Solicitante.de(usuario(true));
        SalaCatalogo a = sala(1L, "A", SALA_01, 5, false);
        SalaCatalogo b = sala(4L, "B", SALA_FOCUS, 2, false);

        String id = ReservaMicrosoftService.transactionId(ana, List.of(a, b), INICIO, FIM);

        assertThat(id).startsWith("agsalas-")
                .isEqualTo(ReservaMicrosoftService.transactionId(ana, List.of(b, a), INICIO, FIM))
                .isNotEqualTo(ReservaMicrosoftService.transactionId(ana, List.of(a), INICIO, FIM))
                .isNotEqualTo(ReservaMicrosoftService.transactionId(ana, List.of(a, b), INICIO, FIM.plusHours(1)));
    }

    @Test
    void adminReservaVariasSalasEmUmUnicoEventoComOMesmoId() {
        livres(SALA_01, SALA_FOCUS);
        when(calendario.criarEvento(any(), eq(List.of(SALA_01, SALA_FOCUS)), eq(List.of()), eq("Treinamento"),
                eq(INICIO), eq(FIM), anyString())).thenReturn(Map.of("id", "evt-7"));
        when(calendario.consultarEvento(any(), eq("evt-7"))).thenReturn(eventoJson("evt-7", false,
                convidado(SALA_01, "resource", "accepted"), convidado(SALA_FOCUS, "resource", "accepted")));

        ConfirmacaoReservaResponse resposta = service.criar(usuario(true), pedido(List.of(4L, 1L), 6, 9, 10, "Treinamento"));

        assertThat(resposta.status()).isEqualTo(StatusAgendamento.CONFIRMADO);
        assertThat(resposta.agendamentos()).hasSize(2);
        assertThat(resposta.agendamentos()).allSatisfy(criada -> assertThat(criada.id()).isEqualTo("evt-7"));
    }

    @Test
    void tituloVazioUsaAssuntoPadrao() {
        livres(SALA_01);
        when(calendario.criarEvento(any(), anyList(), anyList(), eq("Reserva de sala"), any(), any(), anyString()))
                .thenReturn(Map.of("id", "evt-1"));
        when(calendario.consultarEvento(any(), anyString())).thenReturn(
                eventoJson("evt-1", false, convidado(SALA_01, "resource", "accepted")));

        assertThat(service.criar(usuario(false), pedido(List.of(1L), 3, 9, 10, "  ")).id()).isEqualTo("evt-1");
    }

    // ---------------------------------------------------------------- validações

    @Test
    void usuarioComumNaoReservaMaisDeUmaSala() {
        assertThatThrownBy(() -> service.criar(usuario(false), pedido(List.of(1L, 4L), 3, 9, 10, "X")))
                .isInstanceOf(UsuarioSemPermissaoException.class);
    }

    @Test
    void salaRestritaSoParaAdmin() {
        assertThatThrownBy(() -> service.criar(usuario(false), pedido(List.of(10L), 2, 9, 10, "X")))
                .isInstanceOf(UsuarioSemPermissaoException.class);
    }

    @Test
    void usuarioComumNaoReservaPorMaisDeDuasHorasMasAdminPode() {
        assertThatThrownBy(() -> service.criar(usuario(false), pedido(List.of(1L), 3, 9, 13, "X")))
                .isInstanceOf(ValidacaoBuscaException.class)
                .hasMessageContaining("2 horas");

        livres(DIRETORIA, DATA.atTime(9, 0), DATA.atTime(13, 0));
        when(calendario.criarEvento(any(), anyList(), anyList(), anyString(), any(), any(), anyString()))
                .thenReturn(Map.of("id", "evt-2"));
        when(calendario.consultarEvento(any(), anyString())).thenReturn(
                eventoJson("evt-2", false, convidado(DIRETORIA, "resource", "accepted")));

        assertThat(service.criar(usuario(true), pedido(List.of(10L), 2, 9, 13, "Diretoria")).id()).isEqualTo("evt-2");
    }

    @Test
    void rejeitaPassadoFimDeSemanaHorarioInvertidoEPessoasDemais() {
        Authentication ana = usuario(false);
        LocalDate sabado = DATA.with(TemporalAdjusters.next(DayOfWeek.SATURDAY));

        assertThatThrownBy(() -> service.criar(ana, pedidoEm(LocalDate.now().minusDays(1), List.of(1L), 3, 9, 10)))
                .isInstanceOf(ValidacaoBuscaException.class).hasMessageContaining("passado");
        assertThatThrownBy(() -> service.criar(ana, pedidoEm(sabado, List.of(1L), 3, 9, 10)))
                .isInstanceOf(ValidacaoBuscaException.class).hasMessageContaining("segunda a sexta");
        assertThatThrownBy(() -> service.criar(ana, pedido(List.of(1L), 3, 10, 9, "X")))
                .isInstanceOf(br.com.foursys.agendamento_salas.exception.HorarioAgendamentoInvalidoException.class);
        assertThatThrownBy(() -> service.criar(ana, pedido(List.of(1L), 0, 9, 10, "X")))
                .isInstanceOf(ValidacaoBuscaException.class);
        assertThatThrownBy(() -> service.criar(ana, pedido(List.of(4L), 3, 9, 10, "X")))
                .isInstanceOf(CapacidadeNaoSuportadaException.class);
    }

    @Test
    void rejeitaSalaRepetidaSalaInexistenteESalaSemCaixa() {
        Authentication admin = usuario(true);

        assertThatThrownBy(() -> service.criar(admin, pedido(List.of(1L, 1L), 3, 9, 10, "X")))
                .isInstanceOf(ValidacaoBuscaException.class).hasMessageContaining("mais de uma vez");
        assertThatThrownBy(() -> service.criar(admin, pedido(List.of(99L), 3, 9, 10, "X")))
                .isInstanceOf(br.com.foursys.agendamento_salas.exception.SalaInexistenteException.class);
        assertThatThrownBy(() -> service.criar(admin, pedido(List.of(20L), 1, 9, 10, "X")))
                .isInstanceOf(SalaIndisponivelException.class);
        verify(calendario, never()).consultarDisponibilidade(any(), anyList(), any(), any(), anyInt());
    }

    @Test
    void reservaEmNomeDeOutraPessoaAindaNaoExisteComOCalendario() {
        CriarAgendamentoRequest emNomeDeOutro = new CriarAgendamentoRequest(
                List.of(new SalaRef(1L)), DATA, LocalTime.of(9, 0), LocalTime.of(10, 0), 3,
                new CriarAgendamentoRequest.UsuarioRef(5L), "X");

        assertThatThrownBy(() -> service.criar(usuario(false), emNomeDeOutro))
                .isInstanceOf(UsuarioSemPermissaoException.class);
        assertThatThrownBy(() -> service.criar(usuario(true), emNomeDeOutro))
                .isInstanceOf(ValidacaoBuscaException.class).hasMessageContaining("em nome de outra pessoa");
    }

    // ---------------------------------------------------------------- cancelar

    @Test
    void cancelaOEventoDeUmaReservaDeSalaEInvalidaOCache() {
        when(calendario.consultarEvento(any(), eq("evt-1"))).thenReturn(
                eventoJson("evt-1", false, convidado(SALA_01, "resource", "accepted")));

        service.cancelar(usuario(false), "evt-1");

        verify(calendario).cancelarEvento(any(), eq("evt-1"));
        verify(salaService).invalidarCacheDeDisponibilidade();
    }

    @Test
    void eventoInexistenteNaAgendaViraAgendamentoInexistente() {
        when(calendario.consultarEvento(any(), eq("evt-x"))).thenThrow(
                HttpClientErrorException.create(HttpStatus.NOT_FOUND, "nf", HttpHeaders.EMPTY, new byte[0], null));

        assertThatThrownBy(() -> service.cancelar(usuario(false), "evt-x"))
                .isInstanceOf(AgendamentoInexistenteException.class);
        verify(calendario, never()).cancelarEvento(any(), anyString());
    }

    @Test
    void graphRecusandoAExclusaoViraSemPermissao() {
        when(calendario.consultarEvento(any(), eq("evt-1"))).thenReturn(
                eventoJson("evt-1", false, convidado(SALA_01, "resource", "accepted")));
        org.mockito.Mockito.doThrow(
                HttpClientErrorException.create(HttpStatus.FORBIDDEN, "fb", HttpHeaders.EMPTY, new byte[0], null))
                .when(calendario).cancelarEvento(any(), eq("evt-1"));

        assertThatThrownBy(() -> service.cancelar(usuario(false), "evt-1"))
                .isInstanceOf(UsuarioSemPermissaoException.class);
    }

    @Test
    void naoApagaCompromissoQueNaoReservaSalaDoCatalogo() {
        when(calendario.consultarEvento(any(), eq("evt-3"))).thenReturn(
                eventoJson("evt-3", false, convidado("bia@foursys.com.br", "required", "accepted")));

        assertThatThrownBy(() -> service.cancelar(usuario(false), "evt-3"))
                .isInstanceOf(AgendamentoInexistenteException.class);
        verify(calendario, never()).cancelarEvento(any(), anyString());
    }

    // ---------------------------------------------------------------- listar

    @Test
    void listaSoEventosComSalaDoCatalogoUmaLinhaPorSalaComStatusDoConvidado() {
        Map<String, Object> reuniao = eventoJson("evt-1", false,
                convidado(SALA_01, "resource", "accepted"), convidado(SALA_FOCUS, "resource", "none"));
        reuniao.put("subject", "Treinamento");
        Map<String, Object> semSala = eventoJson("evt-2", false, convidado("bia@foursys.com.br", "required", "accepted"));
        Map<String, Object> recusada = eventoJson("evt-3", false, convidado(SALA_01, "resource", "declined"));
        Map<String, Object> cancelada = eventoJson("evt-4", true, convidado(SALA_01, "resource", "accepted"));
        Map<String, Object> outraCaixa = eventoJson("evt-5", false, convidado("sala_xyz@foursys.com.br", "resource", "accepted"));
        when(calendario.listarEventos(any(), any(), any())).thenReturn(
                List.of(reuniao, semSala, recusada, cancelada, outraCaixa).stream().map(Evento::de).toList());

        List<ReservaResponse> reservas = service.listar(usuario(false), null, null, null, false);

        assertThat(reservas).hasSize(5 - 2 + 1); // evt-1 vira 2 linhas; evt-2 e evt-5 não são salas do catálogo
        assertThat(reservas).extracting(ReservaResponse::id)
                .containsExactlyInAnyOrder("evt-1", "evt-1", "evt-3", "evt-4");
        assertThat(reservas).filteredOn(r -> r.salaId().nome().equals("Sala 01") && r.id().equals("evt-1"))
                .singleElement().satisfies(r -> {
                    assertThat(r.status()).isEqualTo(StatusAgendamento.CONFIRMADO);
                    assertThat(r.titulo()).isEqualTo("Treinamento");
                    assertThat(r.dataAgendamento()).isEqualTo(DATA);
                    assertThat(r.horaInicio()).isEqualTo(LocalTime.of(9, 0));
                    assertThat(r.usuarioIdSolicitante().email()).isEqualTo("ana@foursys.com.br");
                });
        assertThat(reservas).filteredOn(r -> r.salaId().nome().equals("Sala Focus"))
                .singleElement().extracting(ReservaResponse::status).isEqualTo(StatusAgendamento.AGUARDANDO_CONFIRMACAO);
        assertThat(reservas).filteredOn(r -> r.id().equals("evt-3"))
                .singleElement().extracting(ReservaResponse::status).isEqualTo(StatusAgendamento.CANCELADO);
        assertThat(reservas).filteredOn(r -> r.id().equals("evt-4"))
                .singleElement().extracting(ReservaResponse::status).isEqualTo(StatusAgendamento.CANCELADO);
    }

    @Test
    void removeDaAgendaEventoDaAplicacaoRecusadoDepoisDaCriacao() {
        Map<String, Object> recusado = eventoJson("evt-recusado", false,
                convidado(SALA_01, "resource", "declined"));
        recusado.put("transactionId", "agsalas-reserva-1");
        Map<String, Object> confirmado = eventoJson("evt-confirmado", false,
                convidado(SALA_FOCUS, "resource", "accepted"));
        confirmado.put("transactionId", "agsalas-reserva-2");
        when(calendario.listarEventos(any(), any(), any()))
                .thenReturn(List.of(Evento.de(recusado), Evento.de(confirmado)));

        List<ReservaResponse> reservas = service.listar(usuario(false), DATA, DATA, null, false);

        assertThat(reservas).extracting(ReservaResponse::id).containsExactly("evt-confirmado");
        verify(calendario).cancelarEvento(any(), eq("evt-recusado"));
        verify(calendario, never()).cancelarEvento(any(), eq("evt-confirmado"));
        verify(salaService).invalidarCacheDeDisponibilidade();
    }

    @Test
    void naoRemoveEventoManualRecusadoNemEventoSemSalaRecusada() {
        Map<String, Object> manual = eventoJson("evt-manual", false,
                convidado(SALA_01, "resource", "declined"));
        Map<String, Object> externo = eventoJson("evt-externo", false,
                convidado("sala-externa@foursys.com.br", "resource", "declined"));
        externo.put("transactionId", "agsalas-externo");
        when(calendario.listarEventos(any(), any(), any()))
                .thenReturn(List.of(Evento.de(manual), Evento.de(externo)));

        List<ReservaResponse> reservas = service.listar(usuario(false), DATA, DATA, null, false);

        assertThat(reservas).extracting(ReservaResponse::id).containsExactly("evt-manual");
        verify(calendario, never()).cancelarEvento(any(), anyString());
    }

    @Test
    void falhaAoApagarEventoRecusadoMantemReservaVisivelParaNovaTentativa() {
        Map<String, Object> recusado = eventoJson("evt-recusado", false,
                convidado(SALA_01, "resource", "declined"));
        recusado.put("transactionId", "agsalas-reserva-1");
        when(calendario.listarEventos(any(), any(), any())).thenReturn(List.of(Evento.de(recusado)));
        org.mockito.Mockito.doThrow(new IllegalStateException("Graph indisponível"))
                .when(calendario).cancelarEvento(any(), eq("evt-recusado"));

        List<ReservaResponse> reservas = service.listar(usuario(false), DATA, DATA, null, false);

        assertThat(reservas).extracting(ReservaResponse::id).containsExactly("evt-recusado");
        assertThat(reservas.get(0).status()).isEqualTo(StatusAgendamento.CANCELADO);
    }

    @Test
    void filtraPorStatusEUsaAJanelaPedida() {

        when(calendario.listarEventos(any(), any(), any())).thenReturn(List.of(
                Evento.de(eventoJson("evt-1", false, convidado(SALA_01, "resource", "accepted"))),
                Evento.de(eventoJson("evt-3", false, convidado(SALA_01, "resource", "declined")))));

        List<ReservaResponse> confirmadas = service.listar(
                usuario(false), DATA, DATA.plusDays(2), StatusAgendamento.CONFIRMADO, false);

        assertThat(confirmadas).extracting(ReservaResponse::id).containsExactly("evt-1");
        verify(calendario).listarEventos(any(), eq(DATA.atStartOfDay()), eq(DATA.plusDays(3).atStartOfDay()));
    }

    @Test
    void listaDeTodosOsUsuariosNaoExisteComOCalendario() {
        assertThatThrownBy(() -> service.listar(usuario(false), null, null, null, true))
                .isInstanceOf(UsuarioSemPermissaoException.class);
        assertThatThrownBy(() -> service.listar(usuario(true), null, null, null, true))
                .isInstanceOf(ValidacaoBuscaException.class);
        assertThatThrownBy(() -> service.listar(usuario(false), DATA, DATA.minusDays(1), null, false))
                .isInstanceOf(ValidacaoBuscaException.class);
    }

    // ---------------------------------------------------------------- apoio

    private void livres(String... caixas) {
        livres(caixas[0], INICIO, FIM);
        if (caixas.length > 1) {
            when(calendario.consultarDisponibilidade(any(), anyList(), eq(INICIO), eq(FIM), anyInt()))
                    .thenReturn(java.util.Arrays.stream(caixas).map(c -> agenda(c, Situacao.LIVRE)).toList());
        }
    }

    private void livres(String caixa, LocalDateTime inicio, LocalDateTime fim) {
        when(calendario.consultarDisponibilidade(any(), anyList(), eq(inicio), eq(fim), anyInt()))
                .thenReturn(List.of(agenda(caixa, Situacao.LIVRE)));
    }

    private static AgendaCaixa agenda(String caixa, Situacao situacao) {
        return new AgendaCaixa(caixa, situacao, null, List.of(), null);
    }

    private static CriarAgendamentoRequest pedido(List<Long> salas, int pessoas, int horaInicio, int horaFim, String titulo) {
        return new CriarAgendamentoRequest(
                salas.stream().map(SalaRef::new).toList(), DATA, LocalTime.of(horaInicio, 0),
                LocalTime.of(horaFim, 0), pessoas, null, titulo);
    }

    private static CriarAgendamentoRequest pedidoEm(LocalDate data, List<Long> salas, int pessoas, int horaInicio, int horaFim) {
        return new CriarAgendamentoRequest(
                salas.stream().map(SalaRef::new).toList(), data, LocalTime.of(horaInicio, 0),
                LocalTime.of(horaFim, 0), pessoas, null, "X");
    }

    /** JSON do Graph, no formato que o provider devolve (início 9h–10h da {@link #DATA}). */
    @SafeVarargs
    private static Map<String, Object> eventoJson(String id, boolean cancelado, Map<String, Object>... convidados) {
        Map<String, Object> json = new java.util.HashMap<>();
        json.put("id", id);
        json.put("subject", "Reunião");
        json.put("isCancelled", cancelado);
        json.put("start", Map.of("dateTime", INICIO.toString()));
        json.put("end", Map.of("dateTime", FIM.toString()));
        json.put("attendees", List.of(convidados));
        return json;
    }

    private static Map<String, Object> convidado(String email, String tipo, String resposta) {
        return Map.of("type", tipo, "status", Map.of("response", resposta), "emailAddress", Map.of("address", email));
    }

    private static SalaCatalogo sala(Long id, String nome, String email, Integer capacidade, boolean restrita) {
        return new SalaCatalogo(id, nome, email, capacidade, "Tamboré", restrita);
    }

    private static Authentication usuario(boolean admin) {
        MicrosoftPrincipal principal = new MicrosoftPrincipal("tenant-1", "objeto-1", "ana@foursys.com.br", "Ana", admin);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.authorities());
    }
}
