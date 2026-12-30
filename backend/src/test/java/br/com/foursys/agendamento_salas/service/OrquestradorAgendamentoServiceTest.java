package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties.SalaCatalogo;
import br.com.foursys.agendamento_salas.domain.ConversaAgendamento;

import br.com.foursys.agendamento_salas.dto.request.CriarAgendamentoRequest;
import br.com.foursys.agendamento_salas.dto.request.SelecionarSalaRequest;
import br.com.foursys.agendamento_salas.dto.response.CampoInterpretado;

import br.com.foursys.agendamento_salas.dto.response.ConfirmacaoReservaResponse;
import br.com.foursys.agendamento_salas.dto.response.InterpretarAgendamentoResponse;
import br.com.foursys.agendamento_salas.dto.response.OrquestradorAgendamentoResponse;
import br.com.foursys.agendamento_salas.dto.response.SalaResponse;

import br.com.foursys.agendamento_salas.enums.StatusAgendamento;
import br.com.foursys.agendamento_salas.exception.ConversaNaoEncontradaException;
import br.com.foursys.agendamento_salas.exception.SalaInexistenteException;
import br.com.foursys.agendamento_salas.exception.UsuarioSemPermissaoException;
import br.com.foursys.agendamento_salas.exception.ValidacaoBuscaException;

import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** O assistente com a conversa na memória: dono, validade e identidade Microsoft. */

class OrquestradorAgendamentoServiceTest {

    private static final LocalDate DATA = LocalDate.of(2026, 10, 10);
    private static final LocalTime INICIO = LocalTime.of(14, 0);
    private static final LocalTime FIM = LocalTime.of(15, 0);

    private OllamaService ollamaService;
    private SalaService salaService;

    private ReservaMicrosoftService reservaMicrosoftService;
    private CatalogoSalas catalogoSalas;
    private ConversasEmMemoria conversas;
    private RelogioDeTeste relogio;
    private OrquestradorAgendamentoService orquestrador;

    private Authentication microsoft;
    private Authentication outroMicrosoft;


    @BeforeEach
    void setUp() {
        ollamaService = mock(OllamaService.class);
        salaService = mock(SalaService.class);

        reservaMicrosoftService = mock(ReservaMicrosoftService.class);
        catalogoSalas = mock(CatalogoSalas.class);
        relogio = new RelogioDeTeste(Instant.parse("2026-10-09T12:00:00Z"));
        conversas = new ConversasEmMemoria(Duration.ofMinutes(30), relogio);
        orquestrador = new OrquestradorAgendamentoService(
                conversas, ollamaService, salaService, reservaMicrosoftService, catalogoSalas);


        microsoft = autenticacaoMicrosoft("tenant", "oid-1");
        outroMicrosoft = autenticacaoMicrosoft("tenant", "oid-2");


    }

    // ---------- início e dono da conversa ----------

    @Test
    void iniciarConversaGuardaNaMemoriaEDevolveOId() {
        var resposta = orquestrador.iniciarConversa(microsoft);

        assertNotNull(resposta.conversaId());
        assertEquals(StatusAgendamento.RECEBENDO_SOLICITACAO, resposta.status());
        assertEquals(1, conversas.quantidade());
    }

    @Test
    void conversaDeOutraPessoaNegaAcesso() {
        Long id = orquestrador.iniciarConversa(microsoft).conversaId();

        assertThrows(UsuarioSemPermissaoException.class,
                () -> orquestrador.buscarConversaDoUsuario(id, outroMicrosoft));
        assertThrows(UsuarioSemPermissaoException.class,
                () -> orquestrador.processarMensagem(id, "oi", outroMicrosoft));
        assertThrows(UsuarioSemPermissaoException.class,
                () -> orquestrador.selecionarSala(id, new SelecionarSalaRequest(1L), outroMicrosoft));
        assertThrows(UsuarioSemPermissaoException.class,
                () -> orquestrador.confirmarAgendamento(id, outroMicrosoft));
        verifyNoInteractions(ollamaService, reservaMicrosoftService);

    }


    @Test
    void conversaInexistenteLancaNaoEncontrada() {
        assertThrows(ConversaNaoEncontradaException.class,
                () -> orquestrador.buscarConversaDoUsuario(99L, microsoft));
    }

    @Test
    void conversaVencidaDeixaDeExistir() {
        Long id = orquestrador.iniciarConversa(microsoft).conversaId();

        relogio.avancar(Duration.ofMinutes(31));

        assertThrows(ConversaNaoEncontradaException.class,
                () -> orquestrador.processarMensagem(id, "oi", microsoft));
    }

    // ---------- coleta de informações ----------

    @Test
    void pedeADataQuandoAindaNaoHaInformacao() {
        Long id = orquestrador.iniciarConversa(microsoft).conversaId();
        when(ollamaService.interpretarAgendamento(eq("quero uma sala"), isNull(), isNull(), isNull(), isNull(), isNull()))
                .thenReturn(interpretacao(null, null, null, null, null, null));

        OrquestradorAgendamentoResponse resposta = orquestrador.processarMensagem(id, "quero uma sala", microsoft);

        assertEquals(StatusAgendamento.AGUARDANDO_INFORMACAO, resposta.estado());
        assertEquals("Qual data você deseja realizar o agendamento?", resposta.mensagem());
        assertTrue(resposta.sugestoes().isEmpty());
        verifyNoInteractions(salaService);
    }

    @Test
    void acumulaInformacoesEntreMensagens() {
        Long id = orquestrador.iniciarConversa(microsoft).conversaId();
        when(ollamaService.interpretarAgendamento(eq("dia 10"), any(), any(), any(), any(), any()))
                .thenReturn(interpretacao(DATA, null, null, null, null, null));

        orquestrador.processarMensagem(id, "dia 10", microsoft);
        ConversaAgendamento conversa = orquestrador.buscarConversaDoUsuario(id, microsoft);

        assertEquals(DATA, conversa.getDataAgendamento());

        when(ollamaService.interpretarAgendamento(eq("das 14h"), eq(DATA), isNull(), isNull(), isNull(), isNull()))
                .thenReturn(interpretacao(null, INICIO, null, null, null, null));

        OrquestradorAgendamentoResponse resposta = orquestrador.processarMensagem(id, "das 14h", microsoft);

        assertEquals("Até qual horário você deseja reservar a sala?", resposta.mensagem());
        assertEquals(INICIO, conversa.getHoraInicio());
    }

    @Test
    void duracaoVirraHorarioDeTermino() {
        Long id = orquestrador.iniciarConversa(microsoft).conversaId();
        when(ollamaService.interpretarAgendamento(any(), any(), any(), any(), any(), any()))
                .thenReturn(interpretacao(DATA, INICIO, null, 4, null, 90));
        when(salaService.buscarSalasDisponiveisMicrosoft(any(), any(), any(), any(), any())).thenReturn(List.of());

        orquestrador.processarMensagem(id, "dia 10 as 14h por 1h30", microsoft);

        assertEquals(LocalTime.of(15, 30), orquestrador.buscarConversaDoUsuario(id, microsoft).getHoraFim());
    }

    // ---------- busca de salas ----------

    @Test
    void microsoftBuscaPeloCalendarioEOfereceSugestoesSemSalasRestritas() {
        Long id = orquestrador.iniciarConversa(microsoft).conversaId();
        when(ollamaService.interpretarAgendamento(any(), any(), any(), any(), any(), any()))
                .thenReturn(interpretacao(DATA, INICIO, FIM, 5, null, null));
        when(salaService.buscarSalasDisponiveisMicrosoft(microsoft, DATA, INICIO, FIM, 5)).thenReturn(List.of(
                new SalaResponse(1L, "Sala 01", true, 8, "Tamboré", false),
                new SalaResponse(2L, "Diretoria", true, 10, "Tamboré", true)));

        OrquestradorAgendamentoResponse resposta = orquestrador.processarMensagem(id, "amanhã", microsoft);

        assertEquals(StatusAgendamento.AGUARDANDO_ESCOLHA, resposta.estado());
        assertEquals(1, resposta.sugestoes().size());
        assertEquals("Sala 01", resposta.sugestoes().get(0).nome());

    }

    @Test
    void informaQuandoNaoHaSalasDisponiveis() {
        Long id = orquestrador.iniciarConversa(microsoft).conversaId();
        when(ollamaService.interpretarAgendamento(any(), any(), any(), any(), any(), any()))
                .thenReturn(interpretacao(DATA, INICIO, FIM, 5, null, null));
        when(salaService.buscarSalasDisponiveisMicrosoft(any(), any(), any(), any(), any())).thenReturn(List.of());

        OrquestradorAgendamentoResponse resposta = orquestrador.processarMensagem(id, "amanhã", microsoft);

        assertEquals(StatusAgendamento.ERRO, resposta.estado());
        assertEquals("Não encontrei salas disponíveis para esse horário.", resposta.mensagem());
    }


    // ---------- escolha e confirmação ----------

    @Test
    void selecionarSalaMicrosoftUsaONomeDoCatalogo() {
        Long id = orquestrador.iniciarConversa(microsoft).conversaId();
        when(catalogoSalas.porId(1L)).thenReturn(Optional.of(
                new SalaCatalogo(1L, "Sala 01", "sala_01@foursys.com.br", 8, "Tamboré", false)));

        OrquestradorAgendamentoResponse resposta =
                orquestrador.selecionarSala(id, new SelecionarSalaRequest(1L), microsoft);

        assertEquals(StatusAgendamento.AGUARDANDO_CONFIRMACAO, resposta.estado());
        assertEquals("Você escolheu a sala Sala 01. Deseja confirmar o agendamento?", resposta.mensagem());
    }

    @Test
    void selecionarSalaForaDoCatalogoFalha() {
        Long id = orquestrador.iniciarConversa(microsoft).conversaId();
        when(catalogoSalas.porId(99L)).thenReturn(Optional.empty());

        assertThrows(SalaInexistenteException.class,
                () -> orquestrador.selecionarSala(id, new SelecionarSalaRequest(99L), microsoft));
    }


    @Test
    void confirmarSemDadosCompletosLancaValidacao() {
        Long id = orquestrador.iniciarConversa(microsoft).conversaId();

        assertThrows(ValidacaoBuscaException.class, () -> orquestrador.confirmarAgendamento(id, microsoft));
        verifyNoInteractions(reservaMicrosoftService);
    }

    @Test
    void confirmarMicrosoftCriaOEventoERemoveAConversa() {
        Long id = conversaPronta(microsoft, 1L);
        when(reservaMicrosoftService.criar(eq(microsoft), any())).thenReturn(reservaMicrosoft(StatusAgendamento.CONFIRMADO));

        OrquestradorAgendamentoResponse resposta = orquestrador.confirmarAgendamento(id, microsoft);

        assertEquals(StatusAgendamento.CONFIRMADO, resposta.estado());
        assertEquals("Agendamento realizado com sucesso!", resposta.mensagem());

        ArgumentCaptor<CriarAgendamentoRequest> pedido = ArgumentCaptor.forClass(CriarAgendamentoRequest.class);
        verify(reservaMicrosoftService).criar(eq(microsoft), pedido.capture());
        assertEquals(DATA, pedido.getValue().data());
        assertEquals(INICIO, pedido.getValue().horaInicio());
        assertEquals(FIM, pedido.getValue().horaFim());
        assertEquals(1L, pedido.getValue().salaId().get(0).id());

        assertEquals(0, conversas.quantidade());

    }

    @Test
    void confirmarMicrosoftAguardandoSalaAvisaOUsuario() {
        Long id = conversaPronta(microsoft, 1L);
        when(reservaMicrosoftService.criar(eq(microsoft), any()))
                .thenReturn(reservaMicrosoft(StatusAgendamento.AGUARDANDO_CONFIRMACAO));

        OrquestradorAgendamentoResponse resposta = orquestrador.confirmarAgendamento(id, microsoft);

        assertEquals(StatusAgendamento.AGUARDANDO_CONFIRMACAO, resposta.estado());
        assertEquals("Reserva solicitada! Aguardando a confirmação da sala.", resposta.mensagem());
    }


    @Test
    void falhaNaCriacaoMantemAConversaParaNovaTentativa() {
        Long id = conversaPronta(microsoft, 1L);
        when(reservaMicrosoftService.criar(eq(microsoft), any())).thenThrow(new IllegalStateException("sala ocupada"));

        assertThrows(IllegalStateException.class, () -> orquestrador.confirmarAgendamento(id, microsoft));

        ConversaAgendamento conversa = orquestrador.buscarConversaDoUsuario(id, microsoft);
        assertEquals(StatusAgendamento.AGUARDANDO_CONFIRMACAO, conversa.getStatus());
        assertEquals(1, conversas.quantidade());
    }

    // ---------- apoio ----------

    /** Conversa com data, horários, pessoas e sala escolhida, pronta para confirmar. */
    private Long conversaPronta(Authentication dono, long salaId) {
        Long id = orquestrador.iniciarConversa(dono).conversaId();
        ConversaAgendamento conversa = orquestrador.buscarConversaDoUsuario(id, dono);
        conversa.setDataAgendamento(DATA);
        conversa.setHoraInicio(INICIO);
        conversa.setHoraFim(FIM);
        conversa.setQntdPessoas(5);
        conversa.setSalaEscolhidaId(salaId);
        conversa.setStatus(StatusAgendamento.AGUARDANDO_CONFIRMACAO);
        return id;
    }

    private static ConfirmacaoReservaResponse reservaMicrosoft(StatusAgendamento status) {
        return new ConfirmacaoReservaResponse("evento-1", null, INICIO, FIM, status, null, List.of());
    }

    private static InterpretarAgendamentoResponse interpretacao(
            LocalDate data, LocalTime inicio, LocalTime fim, Integer pessoas, String localizacao, Integer duracao
    ) {
        return new InterpretarAgendamentoResponse(
                new CampoInterpretado<>(data, data != null),
                new CampoInterpretado<>(inicio, inicio != null),
                new CampoInterpretado<>(fim, fim != null),
                new CampoInterpretado<>(pessoas, pessoas != null),
                new CampoInterpretado<>(localizacao, localizacao != null),
                new CampoInterpretado<>(duracao, duracao != null)
        );
    }

    private static Authentication autenticacaoMicrosoft(String tenant, String oid) {
        MicrosoftPrincipal principal = new MicrosoftPrincipal(tenant, oid, oid + "@foursys.com.br", oid, false);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.authorities());
    }

    /** Relógio que só anda quando o teste manda. */
    private static final class RelogioDeTeste extends Clock {
        private Instant agora;

        RelogioDeTeste(Instant inicial) {
            this.agora = inicial;
        }

        void avancar(Duration tempo) {
            agora = agora.plus(tempo);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return agora;
        }
    }
}
