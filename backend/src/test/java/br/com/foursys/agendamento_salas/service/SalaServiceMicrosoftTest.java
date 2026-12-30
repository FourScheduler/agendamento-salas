package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties;
import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties.SalaCatalogo;
import br.com.foursys.agendamento_salas.dto.response.OcupacaoSalaResponse;
import br.com.foursys.agendamento_salas.dto.response.SalaResponse;
import br.com.foursys.agendamento_salas.exception.SalaInexistenteException;
import br.com.foursys.agendamento_salas.exception.ValidacaoBuscaException;
import br.com.foursys.agendamento_salas.integration.graph.GraphIndisponivelException;
import br.com.foursys.agendamento_salas.mapper.SalaMapper;
import br.com.foursys.agendamento_salas.port.out.AgendamentoRepositoryPort;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.AgendaCaixa;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Compromisso;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Situacao;
import br.com.foursys.agendamento_salas.port.out.SalaRepositoryPort;
import br.com.foursys.agendamento_salas.port.out.UsuarioRepositoryPort;
import br.com.foursys.agendamento_salas.security.CustomUserDetails;
import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import br.com.foursys.agendamento_salas.domain.Usuario;
import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Busca de salas pelo calendário (Graph), sem banco. O provider é simulado; ele tem testes próprios. */
class SalaServiceMicrosoftTest {

    private static final LocalDate DATA = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY));
    private static final LocalDateTime JANELA_INICIO = DATA.atTime(14, 0);
    private static final LocalDateTime JANELA_FIM = DATA.atTime(15, 0);

    private final CalendarProvider calendario = mock(CalendarProvider.class);
    private SalaService service;

    @BeforeEach
    void setUp() {
        CatalogoSalas catalogo = new CatalogoSalas(new CatalogoSalasProperties(List.of(
                sala(1L, "Sala 01", "sala_01@foursys.com.br", 5, false),
                sala(4L, "Sala Focus", "sala_focus@foursys.com.br", 2, false),
                sala(20L, "Sala Sem Caixa", null, null, false),

                sala(10L, "Reunião Diretoria", "reuniao_sociosdiretoria@foursys.com.br", 4, true),
                sala(11L, "Cabine 01", "cabinetambore_01@foursys.com.br", 1, false))));
        service = new SalaService(
                mock(SalaRepositoryPort.class), mock(SalaMapper.class), mock(UsuarioRepositoryPort.class),
                mock(AgendamentoRepositoryPort.class), catalogo, calendario, new CacheAgendas(30));
    }

    @Test
    void devolveSomenteSalasLivresComCapacidadeEOrdenaPelaMenorCapacidade() {
        responder(JANELA_INICIO, JANELA_FIM,
                agenda("sala_01@foursys.com.br", Situacao.LIVRE),
                agenda("sala_focus@foursys.com.br", Situacao.LIVRE),
                agenda("reuniao_sociosdiretoria@foursys.com.br", Situacao.OCUPADA),
                agenda("cabinetambore_01@foursys.com.br", Situacao.LIVRE));

        List<SalaResponse> salas = service.buscarSalasDisponiveisMicrosoft(
                usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 2);

        assertThat(salas).extracting(SalaResponse::nome).containsExactly("Sala Focus", "Sala 01");
        assertThat(salas).allSatisfy(sala -> assertThat(sala.disponivel()).isTrue());
    }

    @Test
    void consultaTodasAsCaixasDoCatalogoEmUmaUnicaChamadaSemSalaSemEmail() {

        responder(JANELA_INICIO, JANELA_FIM, agenda("sala_01@foursys.com.br", Situacao.LIVRE));

        service.buscarSalasDisponiveisMicrosoft(usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 1);

        ArgumentCaptor<List<String>> caixas = ArgumentCaptor.forClass(List.class);
        verify(calendario, times(1)).consultarDisponibilidade(any(), caixas.capture(), eq(JANELA_INICIO), eq(JANELA_FIM), anyInt());
        assertThat(caixas.getValue()).containsExactly(
                "sala_01@foursys.com.br", "sala_focus@foursys.com.br",
                "reuniao_sociosdiretoria@foursys.com.br", "cabinetambore_01@foursys.com.br");
    }

    @Test
    void salaIndeterminadaOuSemRespostaNuncaApareceComoLivre() {
        responder(JANELA_INICIO, JANELA_FIM,
                agenda("sala_01@foursys.com.br", Situacao.INDETERMINADA),
                agenda("sala_focus@foursys.com.br", Situacao.LIVRE));

        List<SalaResponse> salas = service.buscarSalasDisponiveisMicrosoft(
                usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 1);

        assertThat(salas).extracting(SalaResponse::nome).containsExactly("Sala Focus");

    }

    @Test
    void salaRestritaVoltaMarcadaParaOFrontEDecidirOQueMostrar() {
        responder(JANELA_INICIO, JANELA_FIM,
                agenda("reuniao_sociosdiretoria@foursys.com.br", Situacao.LIVRE));

        List<SalaResponse> salas = service.buscarSalasDisponiveisMicrosoft(
                usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 4);

        assertThat(salas).singleElement().satisfies(sala -> {
            assertThat(sala.nome()).isEqualTo("Reunião Diretoria");
            assertThat(sala.restrito()).isTrue();
        });
    }

    @Test
    void usuarioComumNaoPodeBuscarMaisDeDuasHorasMasAdminPode() {
        responder(DATA.atTime(9, 0), DATA.atTime(12, 0), agenda("sala_01@foursys.com.br", Situacao.LIVRE));

        assertThatThrownBy(() -> service.buscarSalasDisponiveisMicrosoft(
                usuario(false), DATA, LocalTime.of(9, 0), LocalTime.of(12, 0), 1))
                .isInstanceOf(ValidacaoBuscaException.class)
                .hasMessageContaining("2 horas");
        verifyNoInteractions(calendario);

        assertThat(service.buscarSalasDisponiveisMicrosoft(
                usuario(true), DATA, LocalTime.of(9, 0), LocalTime.of(12, 0), 1)).hasSize(1);
    }

    @Test
    void duasHorasExatasSaoPermitidasParaUsuarioComum() {
        responder(DATA.atTime(9, 0), DATA.atTime(11, 0), agenda("sala_01@foursys.com.br", Situacao.LIVRE));

        assertThat(service.buscarSalasDisponiveisMicrosoft(
                usuario(false), DATA, LocalTime.of(9, 0), LocalTime.of(11, 0), 1)).hasSize(1);
    }

    @Test
    void reaproveitaAsValidacoesDaBusca() {
        assertThatThrownBy(() -> service.buscarSalasDisponiveisMicrosoft(
                usuario(false), DATA, LocalTime.of(15, 0), LocalTime.of(14, 0), 1))
                .isInstanceOf(ValidacaoBuscaException.class);
        assertThatThrownBy(() -> service.buscarSalasDisponiveisMicrosoft(
                usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 0))
                .isInstanceOf(ValidacaoBuscaException.class);
        assertThatThrownBy(() -> service.buscarSalasDisponiveisMicrosoft(
                usuario(false), LocalDate.now().minusDays(1), LocalTime.of(14, 0), LocalTime.of(15, 0), 1))
                .isInstanceOf(ValidacaoBuscaException.class);
        assertThatThrownBy(() -> service.buscarSalasDisponiveisMicrosoft(
                usuario(false), DATA.with(TemporalAdjusters.next(DayOfWeek.SATURDAY)),
                LocalTime.of(14, 0), LocalTime.of(15, 0), 1))
                .isInstanceOf(ValidacaoBuscaException.class);

        verifyNoInteractions(calendario);
    }

    @Test
    void semSalaComCapacidadeSuficienteNaoChamaOGraph() {
        assertThat(service.buscarSalasDisponiveisMicrosoft(
                usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 30)).isEmpty();

        verify(calendario, never()).consultarDisponibilidade(any(), anyList(), any(), any(), anyInt());
    }

    @Test
    void mesmaJanelaDentroDosTrintaSegundosUsaOCacheEMudancaDeJanelaConsultaDeNovo() {
        responder(JANELA_INICIO, JANELA_FIM, agenda("sala_01@foursys.com.br", Situacao.LIVRE));
        responder(DATA.atTime(16, 0), DATA.atTime(17, 0), agenda("sala_01@foursys.com.br", Situacao.LIVRE));

        service.buscarSalasDisponiveisMicrosoft(usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 1);
        service.buscarSalasDisponiveisMicrosoft(usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 5);
        verify(calendario, times(1)).consultarDisponibilidade(any(), anyList(), eq(JANELA_INICIO), eq(JANELA_FIM), anyInt());

        service.buscarSalasDisponiveisMicrosoft(usuario(false), DATA, LocalTime.of(16, 0), LocalTime.of(17, 0), 1);
        verify(calendario, times(1)).consultarDisponibilidade(
                any(), anyList(), eq(DATA.atTime(16, 0)), eq(DATA.atTime(17, 0)), anyInt());
    }

    @Test
    void invalidarOCacheForcaNovaConsulta() {
        responder(JANELA_INICIO, JANELA_FIM, agenda("sala_01@foursys.com.br", Situacao.LIVRE));

        service.buscarSalasDisponiveisMicrosoft(usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 1);
        service.invalidarCacheDeDisponibilidade();
        service.buscarSalasDisponiveisMicrosoft(usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 1);

        verify(calendario, times(2)).consultarDisponibilidade(any(), anyList(), eq(JANELA_INICIO), eq(JANELA_FIM), anyInt());
    }

    @Test
    void respostaComSalaIndeterminadaNaoFicaNoCache() {
        responder(JANELA_INICIO, JANELA_FIM, agenda("sala_01@foursys.com.br", Situacao.INDETERMINADA));

        service.buscarSalasDisponiveisMicrosoft(usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 1);
        service.buscarSalasDisponiveisMicrosoft(usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 1);

        verify(calendario, times(2)).consultarDisponibilidade(any(), anyList(), eq(JANELA_INICIO), eq(JANELA_FIM), anyInt());
    }

    @Test
    void falhaDoGraphSobeParaOHandlerEmVezDeVirarListaVazia() {
        when(calendario.consultarDisponibilidade(any(), anyList(), any(), any(), anyInt()))
                .thenThrow(new GraphIndisponivelException("Graph fora do ar", 3L, null)
);

        assertThatThrownBy(() -> service.buscarSalasDisponiveisMicrosoft(
                usuario(false), DATA, LocalTime.of(14, 0), LocalTime.of(15, 0), 1))
                .isInstanceOf(GraphIndisponivelException.class);
    }

    @Test
    void ocupacoesRecortamNoDiaEIgnoramCompromissosQueNaoBloqueiam() {
        LocalDateTime inicioDoDia = DATA.atStartOfDay();
        LocalDateTime fimDoDia = DATA.plusDays(1).atStartOfDay();
        responder(inicioDoDia, fimDoDia,
                new AgendaCaixa("sala_01@foursys.com.br", Situacao.OCUPADA, null, List.of(
                        new Compromisso(DATA.atTime(9, 0), DATA.atTime(10, 30), "busy"),
                        new Compromisso(DATA.atTime(12, 0), DATA.atTime(13, 0), "free"),
                        new Compromisso(DATA.atTime(14, 0), DATA.atTime(15, 0), "tentative"),
                        new Compromisso(DATA.minusDays(1).atTime(22, 0), DATA.atTime(1, 0), "oof"),
                        new Compromisso(DATA.atTime(23, 0), DATA.plusDays(1).atTime(2, 0), "busy")), null),
                agenda("sala_focus@foursys.com.br", Situacao.LIVRE));

        List<OcupacaoSalaResponse> ocupacoes = service.buscarOcupacoesMicrosoft(usuario(false), DATA);

        assertThat(ocupacoes).containsExactly(
                new OcupacaoSalaResponse(1L, LocalTime.of(9, 0), LocalTime.of(10, 30)),
                new OcupacaoSalaResponse(1L, LocalTime.of(14, 0), LocalTime.of(15, 0)),
                new OcupacaoSalaResponse(1L, LocalTime.MIN, LocalTime.of(1, 0)),
                new OcupacaoSalaResponse(1L, LocalTime.of(23, 0), LocalTime.of(23, 59)),
                // Caixas sem resposta do Graph: ocupadas o dia todo, nunca livres.
                new OcupacaoSalaResponse(10L, LocalTime.MIN, LocalTime.of(23, 59)),
                new OcupacaoSalaResponse(11L, LocalTime.MIN, LocalTime.of(23, 59)));
    }

    @Test
    void ocupacoesTratamSalaIndeterminadaComoOcupadaODiaTodo() {
        responder(DATA.atStartOfDay(), DATA.plusDays(1).atStartOfDay(),
                agenda("sala_01@foursys.com.br", Situacao.INDETERMINADA),
                agenda("sala_focus@foursys.com.br", Situacao.LIVRE),
                agenda("reuniao_sociosdiretoria@foursys.com.br", Situacao.LIVRE),
                agenda("cabinetambore_01@foursys.com.br", Situacao.LIVRE));

        assertThat(service.buscarOcupacoesMicrosoft(usuario(false), DATA))
                .containsExactly(new OcupacaoSalaResponse(1L, LocalTime.MIN, LocalTime.of(23, 59)));
    }

    @Test
    void ocupacoesExigemDataValida() {
        assertThatThrownBy(() -> service.buscarOcupacoesMicrosoft(usuario(false), LocalDate.now().minusDays(1)))
                .isInstanceOf(ValidacaoBuscaException.class);
        verifyNoInteractions(calendario);
    }

    @Test
    void buscaSalaDoCatalogoSemBancoInclusiveSemCaixa() {
        assertThat(service.buscarSalaDoCatalogo(20L)).satisfies(sala -> {
            assertThat(sala.nome()).isEqualTo("Sala Sem Caixa");

            assertThat(sala.disponivel()).isFalse();
            assertThat(sala.restrito()).isFalse();
        });
        assertThat(service.buscarSalaDoCatalogo(10L).restrito()).isTrue();
        assertThatThrownBy(() -> service.buscarSalaDoCatalogo(99L)).isInstanceOf(SalaInexistenteException.class);
    }

    @Test
    void usuarioLocalTambemTemPerfilResolvidoSemConsultarBanco() {
        Usuario local = Usuario.builder().id(7L).email("local@foursys.com.br").nome("Local")
                .perfilUsuario(PerfilUsuario.ADMIN).build();
        Authentication autenticacao = new UsernamePasswordAuthenticationToken(new CustomUserDetails(local), null, List.of());
        responder(DATA.atTime(9, 0), DATA.atTime(12, 0), agenda("sala_01@foursys.com.br", Situacao.LIVRE));

        assertThat(service.buscarSalasDisponiveisMicrosoft(
                autenticacao, DATA, LocalTime.of(9, 0), LocalTime.of(12, 0), 1)).hasSize(1);
    }

    private void responder(LocalDateTime inicio, LocalDateTime fim, AgendaCaixa... agendas) {
        when(calendario.consultarDisponibilidade(any(), anyList(), eq(inicio), eq(fim), anyInt()))
                .thenReturn(List.of(agendas));
    }

    private static AgendaCaixa agenda(String caixa, Situacao situacao) {
        return new AgendaCaixa(caixa, situacao, null, List.of(), null);
    }

    private static SalaCatalogo sala(Long id, String nome, String email, Integer capacidade, boolean restrita) {
        return new SalaCatalogo(id, nome, email, capacidade, "Tamboré", restrita);
    }

    private static Authentication usuario(boolean admin) {
        MicrosoftPrincipal principal = new MicrosoftPrincipal("tenant-1", "objeto-1", "ana@foursys.com.br", "Ana", admin);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.authorities());
    }
}
