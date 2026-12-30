package br.com.foursys.agendamento_salas.integration.graph;

import br.com.foursys.agendamento_salas.port.out.CalendarProvider.AgendaCaixa;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Situacao;
import br.com.foursys.agendamento_salas.security.MicrosoftPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GraphCalendarProviderTests {

    private static final String TID = "8f3cafe0-bbf4-49a1-b476-76d5e343c5bc";
    private static final String OID = "3d54525b-ea1c-4afa-93fe-ac7771ca3c5d";
    private static final String BASE = "https://graph.teste/v1.0";
    private static final String SCHEDULE = BASE + "/me/calendar/getSchedule";
    private static final LocalDateTime INICIO = LocalDateTime.of(2027, 1, 4, 9, 0);
    private static final LocalDateTime FIM = LocalDateTime.of(2027, 1, 4, 11, 0);

    private GraphTokenStore store;
    private MockRestServiceServer servidor;
    private GraphCalendarProvider provedor;
    private final List<Duration> pausas = new ArrayList<>();
    private final Authentication usuario = UsernamePasswordAuthenticationToken.authenticated(
            new MicrosoftPrincipal(TID, OID, "lucas@exemplo.com", "Lucas", false), null, List.of());

    @BeforeEach
    void preparar() {
        store = new MemoriaGraphTokenStore();

        RestClient.Builder builder = RestClient.builder();
        servidor = MockRestServiceServer.bindTo(builder).build();
        provedor = new GraphCalendarProvider(store, builder, BASE, Duration.ofSeconds(10), pausas::add);
    }

    @Test
    void buscaUsuariosComTokenDelegadoEFallbackParaUpn() {
        comTokenValido();
        servidor.expect(request -> {
                    assertThat(request.getURI().getRawPath()).isEqualTo("/v1.0/users");
                    assertThat(java.net.URLDecoder.decode(request.getURI().getRawQuery(), java.nio.charset.StandardCharsets.UTF_8))
                            .contains("$search=").contains("$top=15");
                })

                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer token-do-lucas"))
                .andExpect(header("ConsistencyLevel", "eventual"))
                .andRespond(withSuccess("""
                        {"value":[{"id":"1","displayName":"Ana","mail":"ana@exemplo.com"},
                          {"id":"2","displayName":"Bruno","mail":null,"userPrincipalName":"bruno@exemplo.com"},
                          {"id":"3","displayName":"Sem email","mail":null}]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(provedor.buscarUsuarios(usuario, "an"))
                .extracting(p -> p.email())
                .containsExactly("ana@exemplo.com", "bruno@exemplo.com");
        servidor.verify();
    }

    @Test
    void buscaUsuariosRecusaTermoInvalidoAntesDeConsultarOGraph() {
        assertThatThrownBy(() -> provedor.buscarUsuarios(usuario, "a"))
                .isInstanceOf(br.com.foursys.agendamento_salas.exception.ValidacaoBuscaException.class);
        servidor.verify();
    }

    // ---------------------------------------------------------------- getSchedule


    @Test
    void consultaDisponibilidadeComOTokenDoUsuarioNaAgendaDele() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer token-do-lucas"))
                .andExpect(header("Prefer", "outlook.timezone=\"E. South America Standard Time\""))
                .andExpect(jsonPath("$.schedules[0]").value("sala01@exemplo.com"))
                .andExpect(jsonPath("$.startTime.dateTime").value("2027-01-04T09:00:00"))
                .andExpect(jsonPath("$.startTime.timeZone").value("E. South America Standard Time"))
                .andExpect(jsonPath("$.availabilityViewInterval").value(30))
                .andRespond(withSuccess("{\"value\":[{\"scheduleId\":\"sala01@exemplo.com\",\"availabilityView\":\"0000\","
                        + "\"scheduleItems\":[]}]}", MediaType.APPLICATION_JSON));

        List<AgendaCaixa> agendas = provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30);

        assertThat(agendas).singleElement().satisfies(agenda -> {
            assertThat(agenda.caixa()).isEqualTo("sala01@exemplo.com");
            assertThat(agenda.situacao()).isEqualTo(Situacao.LIVRE);
        });
        servidor.verify();
    }

    @Test
    void leOsHorariosExatosDosCompromissosEMarcaAsalaComoOcupada() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE))
                .andRespond(withSuccess("""
                        {"value":[{"scheduleId":"sala01@exemplo.com","availabilityView":"0220",
                          "scheduleItems":[{"status":"busy",
                            "start":{"dateTime":"2027-01-04T09:30:00.0000000","timeZone":"E. South America Standard Time"},
                            "end":{"dateTime":"2027-01-04T10:30:00.0000000","timeZone":"E. South America Standard Time"}}]}]}
                        """, MediaType.APPLICATION_JSON));

        List<AgendaCaixa> agendas = provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30);

        AgendaCaixa agenda = agendas.get(0);
        assertThat(agenda.situacao()).isEqualTo(Situacao.OCUPADA);
        assertThat(agenda.compromissos()).singleElement().satisfies(compromisso -> {
            assertThat(compromisso.inicio()).isEqualTo(LocalDateTime.of(2027, 1, 4, 9, 30));
            assertThat(compromisso.fim()).isEqualTo(LocalDateTime.of(2027, 1, 4, 10, 30));
            assertThat(compromisso.status()).isEqualTo("busy");
        });
    }

    @Test
    void compromissoMarcadoComoLivreNaoOcupaASala() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE))
                .andRespond(withSuccess("""
                        {"value":[{"scheduleId":"sala01@exemplo.com","availabilityView":"0000",
                          "scheduleItems":[{"status":"free",
                            "start":{"dateTime":"2027-01-04T09:00:00.0000000","timeZone":"E. South America Standard Time"},
                            "end":{"dateTime":"2027-01-04T10:00:00.0000000","timeZone":"E. South America Standard Time"}}]}]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(provedor.consultarDisponibilidade(usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30))
                .extracting(AgendaCaixa::situacao).containsExactly(Situacao.LIVRE);
    }

    @Test
    void caixaComErroOuAusenteNaRespostaFicaIndeterminadaNuncaLivre() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE))
                .andRespond(withSuccess("""
                        {"value":[{"scheduleId":"sala01@exemplo.com",
                          "error":{"message":"Caixa não encontrada","responseCode":"ErrorMailRecipientNotFound"}}]}
                        """, MediaType.APPLICATION_JSON));

        List<AgendaCaixa> agendas = provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com", "sala02@exemplo.com"), INICIO, FIM, 30);

        assertThat(agendas).extracting(AgendaCaixa::situacao)
                .containsExactly(Situacao.INDETERMINADA, Situacao.INDETERMINADA);
        assertThat(agendas.get(0).erro()).isEqualTo("Caixa não encontrada");
        assertThat(agendas.get(1).erro()).isNotBlank();
    }

    @Test
    void identificaACaixaIgnorandoMaiusculasEMantemAOrdemPedida() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE))
                .andRespond(withSuccess("""
                        {"value":[{"scheduleId":"SALA02@exemplo.com","availabilityView":"2222","scheduleItems":[]},
                                  {"scheduleId":"sala01@exemplo.com","availabilityView":"0000","scheduleItems":[]}]}
                        """, MediaType.APPLICATION_JSON));

        List<AgendaCaixa> agendas = provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com", "sala02@exemplo.com"), INICIO, FIM, 30);

        assertThat(agendas).extracting(AgendaCaixa::caixa).containsExactly("sala01@exemplo.com", "sala02@exemplo.com");
        assertThat(agendas).extracting(AgendaCaixa::situacao).containsExactly(Situacao.LIVRE, Situacao.OCUPADA);
    }

    @Test
    void semCaixasNaoChamaOGraph() {
        assertThat(provedor.consultarDisponibilidade(usuario, List.of(), INICIO, FIM, 30)).isEmpty();
        servidor.verify();
    }

    @Test
    void divideAConsultaEmLotesDeNoMaximo20Caixas() {
        comTokenValido();
        List<String> caixas = IntStream.rangeClosed(1, 45).mapToObj(i -> "sala%02d@exemplo.com".formatted(i)).toList();
        servidor.expect(requestTo(SCHEDULE))
                .andExpect(jsonPath("$.schedules.length()").value(20))
                .andExpect(jsonPath("$.schedules[0]").value("sala01@exemplo.com"))
                .andRespond(withSuccess(todasLivres(caixas.subList(0, 20)), MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(SCHEDULE))
                .andExpect(jsonPath("$.schedules.length()").value(20))
                .andExpect(jsonPath("$.schedules[0]").value("sala21@exemplo.com"))
                .andRespond(withSuccess(todasLivres(caixas.subList(20, 40)), MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(SCHEDULE))
                .andExpect(jsonPath("$.schedules.length()").value(5))
                .andExpect(jsonPath("$.schedules[0]").value("sala41@exemplo.com"))
                .andRespond(withSuccess(todasLivres(caixas.subList(40, 45)), MediaType.APPLICATION_JSON));

        List<AgendaCaixa> agendas = provedor.consultarDisponibilidade(usuario, caixas, INICIO, FIM, 30);

        assertThat(agendas).hasSize(45);
        assertThat(agendas).extracting(AgendaCaixa::caixa).containsExactlyElementsOf(caixas);
        assertThat(agendas).extracting(AgendaCaixa::situacao).containsOnly(Situacao.LIVRE);
        servidor.verify();
    }

    @Test
    void caixaRepetidaNoPedidoEConsultadaUmaSoVez() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE))
                .andExpect(jsonPath("$.schedules.length()").value(1))
                .andRespond(withSuccess(todasLivres(List.of("sala01@exemplo.com")), MediaType.APPLICATION_JSON));

        assertThat(provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com", "sala01@exemplo.com"), INICIO, FIM, 30)).hasSize(1);
        servidor.verify();
    }

    // ---------------------------------------------------------------- 429, 401, 403, 404 e timeout

    @Test
    void em429EsperaORetryAfterETentaDeNovoComSucesso() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "2"));
        servidor.expect(requestTo(SCHEDULE))
                .andRespond(withSuccess(todasLivres(List.of("sala01@exemplo.com")), MediaType.APPLICATION_JSON));

        List<AgendaCaixa> agendas = provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30);

        assertThat(agendas).extracting(AgendaCaixa::situacao).containsExactly(Situacao.LIVRE);
        assertThat(pausas).containsExactly(Duration.ofSeconds(2));
        servidor.verify();
    }

    @Test
    void em429PersistenteTentaUmaVezMaisEFalhaComIndisponivel() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "2"));
        servidor.expect(requestTo(SCHEDULE))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "3"));

        assertThatThrownBy(() -> provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30))
                .isInstanceOfSatisfying(GraphIndisponivelException.class,
                        ex -> assertThat(ex.getTentarNovamenteEmSegundos()).isEqualTo(3L));

        assertThat(pausas).containsExactly(Duration.ofSeconds(2));
        servidor.verify();
    }

    @Test
    void em429SemRetryAfterUsaUmSegundoDeEspera() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        servidor.expect(requestTo(SCHEDULE))
                .andRespond(withSuccess(todasLivres(List.of("sala01@exemplo.com")), MediaType.APPLICATION_JSON));

        provedor.consultarDisponibilidade(usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30);

        assertThat(pausas).containsExactly(Duration.ofSeconds(1));
    }

    @Test
    void retryAfterMaiorQueOLimiteNaoPrendeAThreadEFalhaNaHora() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "60"));

        assertThatThrownBy(() -> provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30))
                .isInstanceOfSatisfying(GraphIndisponivelException.class,
                        ex -> assertThat(ex.getTentarNovamenteEmSegundos()).isEqualTo(60L));

        assertThat(pausas).isEmpty();
        servidor.verify();
    }

    @Test
    void repeticaoAposRateLimitReenviaOMesmoTransactionId() {
        comTokenValido();
        servidor.expect(requestTo(BASE + "/me/events"))
                .andExpect(jsonPath("$.transactionId").value("tx-1"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "1"));
        servidor.expect(requestTo(BASE + "/me/events"))
                .andExpect(jsonPath("$.transactionId").value("tx-1"))
                .andRespond(withSuccess("{\"id\":\"evt-1\"}", MediaType.APPLICATION_JSON));

        Map<String, Object> evento = provedor.criarEvento(usuario, "sala01@exemplo.com", "Teste",
                LocalDateTime.of(2027, 1, 4, 9, 0), LocalDateTime.of(2027, 1, 4, 9, 30), "tx-1");

        assertThat(evento).containsEntry("id", "evt-1");
        servidor.verify();
    }

    @Test
    void http401DoGraphPedeNovoLogin() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30))
                .isInstanceOf(GraphSemAcessoException.class);
        assertThat(pausas).isEmpty();
    }

    @Test
    void http403SegueSemTraducaoParaDiagnosticarPermissao() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30))
                .isInstanceOf(HttpClientErrorException.Forbidden.class);
    }

    @Test
    void http404SegueSemTraducaoAoConsultarEventoInexistente() {
        comTokenValido();
        servidor.expect(requestTo(BASE + "/me/events/evt-x?$select=id,subject,start,end,attendees,isCancelled,transactionId"))

                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> provedor.consultarEvento(usuario, "evt-x"))
                .isInstanceOf(HttpClientErrorException.NotFound.class);
    }

    @Test
    void timeoutDeLeituraViraIndisponivel() {
        comTokenValido();
        servidor.expect(requestTo(SCHEDULE)).andRespond(withException(new SocketTimeoutException("read timed out")));

        assertThatThrownBy(() -> provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30))
                .isInstanceOf(GraphIndisponivelException.class);
    }

    // ---------------------------------------------------------------- eventos

    @Test
    void criaUmUnicoEventoConvidandoVariasSalasEPessoasOpcionais() {
        comTokenValido();
        servidor.expect(requestTo(BASE + "/me/events"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.attendees.length()").value(3))
                .andExpect(jsonPath("$.attendees[0].emailAddress.address").value("sala01@exemplo.com"))
                .andExpect(jsonPath("$.attendees[0].type").value("resource"))
                .andExpect(jsonPath("$.attendees[1].emailAddress.address").value("sala02@exemplo.com"))
                .andExpect(jsonPath("$.attendees[1].type").value("resource"))
                .andExpect(jsonPath("$.attendees[2].emailAddress.address").value("bia@exemplo.com"))
                .andExpect(jsonPath("$.attendees[2].type").value("required"))
                .andRespond(withSuccess("{\"id\":\"evt-9\"}", MediaType.APPLICATION_JSON));

        Map<String, Object> evento = provedor.criarEvento(usuario,
                List.of("sala01@exemplo.com", "sala02@exemplo.com"), List.of("bia@exemplo.com"),
                "Treinamento", INICIO, FIM, "tx-9");

        assertThat(evento).containsEntry("id", "evt-9");
        servidor.verify();
    }

    @Test
    void listaEventosDoCalendarViewSeguindoAsPaginasEPreservandoAsRespostasDosConvidados() {
        comTokenValido();
        String pagina1 = """
                {"value":[{"id":"evt-1","subject":"Alinhamento","isCancelled":false,
                 "createdDateTime":"2027-01-01T12:00:00.0000000Z",
                 "start":{"dateTime":"2027-01-04T09:00:00.0000000","timeZone":"E. South America Standard Time"},
                 "end":{"dateTime":"2027-01-04T10:00:00.0000000","timeZone":"E. South America Standard Time"},
                 "attendees":[{"type":"resource","status":{"response":"accepted"},
                               "emailAddress":{"address":"sala01@exemplo.com"}}]}],
                 "@odata.nextLink":"%s/me/calendarView?pagina=2"}""".formatted(BASE);
        String pagina2 = """
                {"value":[{"id":"evt-2","subject":"Almoço","isCancelled":true,
                 "start":{"dateTime":"2027-01-05T12:00:00.0000000","timeZone":"E. South America Standard Time"},
                 "end":{"dateTime":"2027-01-05T13:00:00.0000000","timeZone":"E. South America Standard Time"},
                 "attendees":[{"type":"resource","status":{"response":"declined"},
                               "emailAddress":{"address":"sala02@exemplo.com"}}]}]}""";
        servidor.expect(requestTo(org.hamcrest.Matchers.startsWith(BASE + "/me/calendarView?")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer token-do-lucas"))
                .andExpect(header("Prefer", "outlook.timezone=\"E. South America Standard Time\""))
                .andExpect(requestTo(org.hamcrest.Matchers.containsString("startDateTime=2027-01-04T09:00:00")))
                .andExpect(requestTo(org.hamcrest.Matchers.containsString("endDateTime=2027-01-04T11:00:00")))
                .andRespond(withSuccess(pagina1, MediaType.APPLICATION_JSON));
        servidor.expect(requestTo(BASE + "/me/calendarView?pagina=2"))
                .andExpect(header("Authorization", "Bearer token-do-lucas"))
                .andRespond(withSuccess(pagina2, MediaType.APPLICATION_JSON));

        var eventos = provedor.listarEventos(usuario, INICIO, FIM);

        assertThat(eventos).hasSize(2);
        assertThat(eventos.get(0).id()).isEqualTo("evt-1");
        assertThat(eventos.get(0).inicio()).isEqualTo(LocalDateTime.of(2027, 1, 4, 9, 0));
        assertThat(eventos.get(0).fim()).isEqualTo(LocalDateTime.of(2027, 1, 4, 10, 0));
        assertThat(eventos.get(0).criadoEm()).isEqualTo(LocalDateTime.of(2027, 1, 1, 9, 0));
        assertThat(eventos.get(0).convidados()).hasSize(1);
        assertThat(eventos.get(0).convidados().get(0).recurso()).isTrue();
        assertThat(eventos.get(0).convidados().get(0).resposta()).isEqualTo("accepted");
        assertThat(eventos.get(1).cancelado()).isTrue();
        assertThat(eventos.get(1).convidados().get(0).resposta()).isEqualTo("declined");
        servidor.verify();
    }

    @Test
    void http401AoListarEventosPedeNovoLogin() {
        comTokenValido();
        servidor.expect(requestTo(org.hamcrest.Matchers.startsWith(BASE + "/me/calendarView")))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> provedor.listarEventos(usuario, INICIO, FIM))
                .isInstanceOf(GraphSemAcessoException.class);
    }

    @Test

    void criaEventoNaAgendaDoUsuarioConvidandoASalaComoRecursoETransactionId() {
        comTokenValido();
        servidor.expect(requestTo(BASE + "/me/events"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer token-do-lucas"))
                .andExpect(jsonPath("$.subject").value("Teste"))
                .andExpect(jsonPath("$.start.dateTime").value("2027-01-04T09:00:00"))
                .andExpect(jsonPath("$.end.dateTime").value("2027-01-04T09:30:00"))
                .andExpect(jsonPath("$.start.timeZone").value("E. South America Standard Time"))
                .andExpect(jsonPath("$.attendees[0].emailAddress.address").value("sala01@exemplo.com"))
                .andExpect(jsonPath("$.attendees[0].type").value("resource"))
                .andExpect(jsonPath("$.transactionId").value("tx-1"))
                .andRespond(withSuccess("{\"id\":\"evt-1\"}", MediaType.APPLICATION_JSON));

        Map<String, Object> evento = provedor.criarEvento(usuario, "sala01@exemplo.com", "Teste",
                LocalDateTime.of(2027, 1, 4, 9, 0), LocalDateTime.of(2027, 1, 4, 9, 30), "tx-1");

        assertThat(evento).containsEntry("id", "evt-1");
        servidor.verify();
    }

    @Test
    void consultaOEventoParaVerSeASalaAceitou() {
        comTokenValido();
        servidor.expect(requestTo(BASE + "/me/events/evt-1?$select=id,subject,start,end,attendees,isCancelled,transactionId"))

                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer token-do-lucas"))
                .andRespond(withSuccess(
                        "{\"id\":\"evt-1\",\"attendees\":[{\"status\":{\"response\":\"accepted\"}}]}",
                        MediaType.APPLICATION_JSON));

        Map<String, Object> evento = provedor.consultarEvento(usuario, "evt-1");

        assertThat(evento).containsKey("attendees");
        servidor.verify();
    }

    @Test
    void idRealDeEventoComIgualNoFinalChegaAoGraphCodificadoSemAlteracao() {
        comTokenValido();
        servidor.expect(requestTo(BASE + "/me/events/AAMkAGI2-Teste_abc%3D?$select=id,subject,start,end,attendees,isCancelled,transactionId"))

                .andRespond(withSuccess("{\"id\":\"x\"}", MediaType.APPLICATION_JSON));

        provedor.consultarEvento(usuario, "AAMkAGI2-Teste_abc=");

        servidor.verify();
    }

    @Test
    void cancelaOEventoApagandoDaAgendaDoOrganizador() {
        comTokenValido();
        servidor.expect(requestTo(BASE + "/me/events/evt-1"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("Authorization", "Bearer token-do-lucas"))
                .andRespond(withNoContent());

        provedor.cancelarEvento(usuario, "evt-1");

        servidor.verify();
    }

    // ---------------------------------------------------------------- token

    @Test
    void semTokenNaoCriaEventoNemChamaOGraph() {
        assertThatThrownBy(() -> provedor.criarEvento(usuario, "sala01@exemplo.com", "Teste",
                LocalDateTime.of(2027, 1, 4, 9, 0), LocalDateTime.of(2027, 1, 4, 9, 30), "tx-1"))
                .isInstanceOf(GraphSemAcessoException.class);
        servidor.verify();
    }

    @Test
    void semTokenGuardadoPedeNovoLoginSemChamarOGraph() {
        assertThatThrownBy(() -> provedor.consultarDisponibilidade(
                usuario, List.of("sala01@exemplo.com"), INICIO, FIM, 30))
                .isInstanceOf(GraphSemAcessoException.class);
        servidor.verify();
    }

    @Test
    void repositorioGuardaORemoveOTokenPelaIdentidadeTidOid() {
        var repositorio = new GraphAuthorizedClientRepository(store);
        OAuth2AuthorizedClient autorizado = autorizado("abc", Instant.now().plusSeconds(3600));

        repositorio.saveAuthorizedClient(autorizado, usuario, null, null);
        assertThat(store.buscar(TID + ":" + OID)).contains(autorizado);
        assertThat((OAuth2AuthorizedClient) repositorio.loadAuthorizedClient("entra", usuario, null)).isSameAs(autorizado);

        repositorio.removeAuthorizedClient("entra", usuario, null, null);
        assertThat(store.buscar(TID + ":" + OID)).isEmpty();
    }

    // ---------------------------------------------------------------- apoio

    private void comTokenValido() {
        store.salvar(TID + ":" + OID, autorizado("token-do-lucas", Instant.now().plusSeconds(3600)));
    }

    private static String todasLivres(List<String> caixas) {
        String itens = String.join(",", caixas.stream()
                .map(c -> "{\"scheduleId\":\"" + c + "\",\"availabilityView\":\"0000\",\"scheduleItems\":[]}")
                .toList());
        return "{\"value\":[" + itens + "]}";
    }

    private static OAuth2AuthorizedClient autorizado(String accessToken, Instant expiraEm) {
        ClientRegistration registro = ClientRegistration.withRegistrationId("entra")
                .clientId("4edb4f76-737e-46c4-a9b6-1b69eb4fec5f")
                .clientSecret("segredo")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://localhost:4200/api/auth/sso/retorno/microsoft")
                .authorizationUri("https://login.teste/authorize")
                .tokenUri("https://login.teste/token")
                .build();
        Instant agora = Instant.now();
        return new OAuth2AuthorizedClient(registro, "usuario",
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, accessToken, agora, expiraEm,
                        Set.of("Calendars.ReadWrite")),
                new OAuth2RefreshToken("refresh", agora));
    }
}
