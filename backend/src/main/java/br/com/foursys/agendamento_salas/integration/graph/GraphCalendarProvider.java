package br.com.foursys.agendamento_salas.integration.graph;

import br.com.foursys.agendamento_salas.port.out.CalendarProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.ClientAuthorizationException;
import org.springframework.security.oauth2.client.OAuth2AuthorizationContext;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.RefreshTokenOAuth2AuthorizedClientProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import br.com.foursys.agendamento_salas.exception.ValidacaoBuscaException;

import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Adaptador do {@link CalendarProvider} para o Microsoft Graph, usando o token DELEGADO do usuário logado:
 * o que for lido ou criado acontece na agenda dele. Renova o token de acesso com o refresh token quando
 * está para expirar.
 *
 * <p>Falhas do Graph: HTTP 401 vira {@link GraphSemAcessoException}; HTTP 429 espera o {@code Retry-After},
 * tenta uma vez mais e, persistindo, vira {@link GraphIndisponivelException}; timeout de conexão ou leitura
 * também. Demais erros HTTP (403, 404...) seguem como {@code RestClientResponseException}.
 */
@Component
public class GraphCalendarProvider implements CalendarProvider {

    /** Nome Windows do fuso de Brasília, aceito pelo Graph em dateTimeTimeZone e no cabeçalho Prefer. */
    static final String FUSO = "E. South America Standard Time";
    /** Limite do Graph para {@code getSchedule}: até 20 caixas por chamada. */
    static final int MAX_CAIXAS_POR_CONSULTA = 20;
    /** Itens por página do calendarView e teto de páginas seguidas (proteção contra laço infinito). */
    static final int TAMANHO_PAGINA = 100;
    static final int MAX_PAGINAS = 20;


    private static final DateTimeFormatter ISO_LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Duration ESPERA_PADRAO = Duration.ofSeconds(1);


    /** Pausa entre a primeira tentativa e a repetição após HTTP 429; separada para os testes não dormirem. */
    @FunctionalInterface
    interface Espera {
        void aguardar(Duration duracao) throws InterruptedException;
    }

    private final GraphTokenStore store;
    private final RestClient restClient;
    private final Duration esperaMaxima;
    private final Espera espera;
    private final RefreshTokenOAuth2AuthorizedClientProvider renovador = new RefreshTokenOAuth2AuthorizedClientProvider();

    @Autowired
    public GraphCalendarProvider(
            GraphTokenStore store,
            @Value("${app.graph.base-url:https://graph.microsoft.com/v1.0}") String baseUrl,
            @Value("${app.graph.connect-timeout-ms:5000}") long connectTimeoutMs,
            @Value("${app.graph.read-timeout-ms:15000}") long readTimeoutMs,
            @Value("${app.graph.max-retry-after-seconds:10}") long maxRetryAfterSegundos
    ) {
        this(store, RestClient.builder().requestFactory(fabricaComTimeouts(connectTimeoutMs, readTimeoutMs)),
                baseUrl, Duration.ofSeconds(maxRetryAfterSegundos), duracao -> Thread.sleep(duracao));
    }

    /** Usado nos testes, para trocar o transporte HTTP por um servidor simulado e a pausa por um registro. */
    GraphCalendarProvider(
            GraphTokenStore store, RestClient.Builder builder, String baseUrl, Duration esperaMaxima, Espera espera
    ) {
        this.store = store;
        this.restClient = builder.baseUrl(baseUrl).build();
        this.esperaMaxima = esperaMaxima;
        this.espera = espera;
    }

    /** Busca somente perfis básicos no diretório; não retorna usuários sem endereço convidável. */
    @Override
    public List<UsuarioDiretorio> buscarUsuarios(Authentication usuario, String termo) {

        if (termo == null || termo.trim().length() < 2 || termo.trim().length() > 80
                || termo.chars().anyMatch(c -> Character.isISOControl(c))) {
            throw new ValidacaoBuscaException("Informe de 2 a 80 caracteres para buscar participantes.");
        }
        String token = tokenDeAcesso(usuario);
        // O Graph exige a string de busca entre aspas; escapar barras e aspas antes de interpolar.
        String pesquisa = termo.trim().replace("\\", "\\\\").replace("\"", "\\\"");
        try {
            Map<String, Object> resposta = chamar(() -> restClient.get()
                    .uri(builder -> builder.path("/users")
                             .queryParam("$search", "\"displayName:" + pesquisa + "\" OR \"mail:" + pesquisa + "\"")

                            .queryParam("$select", "id,displayName,mail,userPrincipalName")
                            .queryParam("$top", 15).queryParam("$count", "true").build())
                    .headers(h -> { h.setBearerAuth(token); h.set("ConsistencyLevel", "eventual"); })
                    .retrieve().body(new ParameterizedTypeReference<Map<String, Object>>() {}));
            if (resposta == null || !(resposta.get("value") instanceof List<?> itens)) {
                throw new GraphIndisponivelException("O diretório Microsoft não respondeu corretamente.", null, null);
            }
            List<UsuarioDiretorio> resultado = new ArrayList<>();
            for (Object item : itens) {
                if (item instanceof Map<?, ?> dados) {
                    Object id = dados.get("id");
                    Object nome = dados.get("displayName");
                    Object mail = dados.get("mail");
                    Object upn = dados.get("userPrincipalName");
                    String email = mail instanceof String m && !m.isBlank() ? m : upn instanceof String u ? u : null;
                    if (id instanceof String chave && nome instanceof String exibicao && email != null && email.contains("@")) {
                        resultado.add(new UsuarioDiretorio(chave, exibicao, email));
                    }
                }
            }
            return resultado;
        } catch (HttpClientErrorException.Forbidden ex) {
            throw new GraphSemAcessoException();
        }
    }


    private static JdkClientHttpRequestFactory fabricaComTimeouts(long connectTimeoutMs, long readTimeoutMs) {

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(httpClient);
        fabrica.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return fabrica;
    }

    /**
     * Disponibilidade das caixas via {@code POST /me/calendar/getSchedule}, em lotes de até
     * {@value #MAX_CAIXAS_POR_CONSULTA} caixas por chamada.
     */
    @Override
    public List<AgendaCaixa> consultarDisponibilidade(
            Authentication usuario, List<String> caixas, LocalDateTime inicio, LocalDateTime fim, int intervaloMinutos
    ) {
        List<String> pedidas = new ArrayList<>(new LinkedHashSet<>(caixas));
        if (pedidas.isEmpty()) {
            return List.of();
        }
        String token = tokenDeAcesso(usuario);

        List<AgendaCaixa> resultado = new ArrayList<>(pedidas.size());
        for (int i = 0; i < pedidas.size(); i += MAX_CAIXAS_POR_CONSULTA) {
            List<String> lote = pedidas.subList(i, Math.min(i + MAX_CAIXAS_POR_CONSULTA, pedidas.size()));
            Map<String, Object> resposta = consultarLote(token, lote, inicio, fim, intervaloMinutos);
            resultado.addAll(interpretar(lote, resposta));
        }
        return resultado;
    }

    private Map<String, Object> consultarLote(
            String token, List<String> lote, LocalDateTime inicio, LocalDateTime fim, int intervaloMinutos
    ) {
        Map<String, Object> corpo = Map.of(
                "schedules", lote,
                "startTime", Map.of("dateTime", inicio.format(ISO_LOCAL), "timeZone", FUSO),
                "endTime", Map.of("dateTime", fim.format(ISO_LOCAL), "timeZone", FUSO),
                "availabilityViewInterval", intervaloMinutos
        );

        return chamar(() -> restClient.post()
                .uri("/me/calendar/getSchedule")
                .headers(h -> {
                    h.setBearerAuth(token);
                    h.set("Prefer", "outlook.timezone=\"" + FUSO + "\"");
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(corpo)
                .retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() {
                }));
    }

    /**
     * Cria um evento na agenda do usuário (ele é o organizador) convidando a sala como recurso, via
     * {@code POST /me/events}. O {@code transactionId} impede evento duplicado se a chamada for repetida.
     */
    @Override
    public Map<String, Object> criarEvento(
            Authentication usuario, List<String> caixasSala, List<String> convidados, String assunto,
            LocalDateTime inicio, LocalDateTime fim, String transactionId
    ) {
        String token = tokenDeAcesso(usuario);
        List<Map<String, Object>> participantes = new ArrayList<>();
        for (String caixa : caixasSala) {
            participantes.add(Map.of("emailAddress", Map.of("address", caixa), "type", "resource"));
        }
        for (String pessoa : convidados) {
            participantes.add(Map.of("emailAddress", Map.of("address", pessoa), "type", "required"));
        }
        Map<String, Object> corpo = Map.of(
                "subject", assunto,
                "start", Map.of("dateTime", inicio.format(ISO_LOCAL), "timeZone", FUSO),
                "end", Map.of("dateTime", fim.format(ISO_LOCAL), "timeZone", FUSO),
                "attendees", participantes,
                "transactionId", transactionId
        );


        return chamar(() -> restClient.post()
                .uri("/me/events")
                .headers(h -> {
                    h.setBearerAuth(token);
                    h.set("Prefer", "outlook.timezone=\"" + FUSO + "\"");
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(corpo)
                .retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() {
                }));
    }

    @Override
    public Map<String, Object> consultarEvento(Authentication usuario, String eventoId) {
        String token = tokenDeAcesso(usuario);
        return chamar(() -> restClient.get()
                .uri("/me/events/{id}?$select=id,subject,start,end,attendees,isCancelled,transactionId", eventoId)

                .headers(h -> {
                    h.setBearerAuth(token);
                    h.set("Prefer", "outlook.timezone=\"" + FUSO + "\"");
                })
                .retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() {
                }));
    }

    /**
     * Eventos da agenda do usuário na janela via {@code GET /me/calendarView}, seguindo o
     * {@code @odata.nextLink} até acabarem as páginas (com um teto de segurança).
     */
    @Override
    public List<Evento> listarEventos(Authentication usuario, LocalDateTime inicio, LocalDateTime fim) {
        String token = tokenDeAcesso(usuario);
        List<Evento> eventos = new ArrayList<>();

        Map<String, Object> pagina = chamar(() -> restClient.get()
                .uri(uriBuilder -> uriBuilder.path("/me/calendarView")
                        .queryParam("startDateTime", inicio.format(ISO_LOCAL))
                        .queryParam("endDateTime", fim.format(ISO_LOCAL))
                         .queryParam("$select", "id,subject,start,end,attendees,isCancelled,createdDateTime,transactionId")

                        .queryParam("$top", TAMANHO_PAGINA)
                        .queryParam("$orderby", "start/dateTime")
                        .build())
                .headers(h -> {
                    h.setBearerAuth(token);
                    h.set("Prefer", "outlook.timezone=\"" + FUSO + "\"");
                })
                .retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() {
                }));

        for (int paginas = 0; pagina != null && paginas < MAX_PAGINAS; paginas++) {
            if (pagina.get("value") instanceof List<?> itens) {
                for (Object item : itens) {
                    if (item instanceof Map<?, ?> json) {
                        eventos.add(Evento.de(json));
                    }
                }
            }
            if (!(pagina.get("@odata.nextLink") instanceof String proxima)) {
                break;
            }
            pagina = chamar(() -> restClient.get()
                    .uri(java.net.URI.create(proxima))
                    .headers(h -> {
                        h.setBearerAuth(token);
                        h.set("Prefer", "outlook.timezone=\"" + FUSO + "\"");
                    })
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {
                    }));
        }
        return eventos;
    }

    @Override
    public void cancelarEvento(Authentication usuario, String eventoId) {

        String token = tokenDeAcesso(usuario);
        chamar(() -> restClient.delete()
                .uri("/me/events/{id}", eventoId)
                .headers(h -> h.setBearerAuth(token))
                .retrieve()
                .toBodilessEntity());
    }

    // ---------------------------------------------------------------- falhas do Graph

    /** Executa a chamada traduzindo 401 e timeouts, e repetindo uma vez após HTTP 429. */
    private <T> T chamar(Supplier<T> chamada) {
        try {
            return enviar(chamada);
        } catch (HttpClientErrorException.TooManyRequests primeira) {
            Long indicadoEmSegundos = retryAfterEmSegundos(primeira);
            Duration pausa = indicadoEmSegundos == null ? ESPERA_PADRAO : Duration.ofSeconds(indicadoEmSegundos);
            if (pausa.compareTo(esperaMaxima) > 0) {
                throw limiteExcedido(indicadoEmSegundos, primeira);
            }
            aguardar(pausa);
            try {
                return enviar(chamada);
            } catch (HttpClientErrorException.TooManyRequests segunda) {
                throw limiteExcedido(retryAfterEmSegundos(segunda), segunda);
            }
        }
    }

    private <T> T enviar(Supplier<T> chamada) {
        try {
            return chamada.get();
        } catch (HttpClientErrorException.Unauthorized ex) {
            throw new GraphSemAcessoException();
        } catch (ResourceAccessException ex) {
            throw new GraphIndisponivelException(
                    "O calendário Microsoft não respondeu a tempo. Tente novamente em instantes.", null, ex);
        }
    }

    private void aguardar(Duration pausa) {
        try {
            espera.aguardar(pausa);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GraphIndisponivelException("Consulta ao calendário Microsoft interrompida.", null, ex);
        }
    }

    private static GraphIndisponivelException limiteExcedido(Long retryAfter, Throwable causa) {
        return new GraphIndisponivelException(
                "O calendário Microsoft está com excesso de chamadas. Tente novamente em instantes.", retryAfter, causa);
    }

    /** {@code Retry-After} em segundos; ausente ou em formato de data devolve nulo (usa-se a espera padrão). */
    private static Long retryAfterEmSegundos(HttpClientErrorException ex) {
        String valor = ex.getResponseHeaders() == null ? null : ex.getResponseHeaders().getFirst("Retry-After");
        if (valor == null) {
            return null;
        }
        try {
            return Math.max(0L, Long.parseLong(valor.trim()));
        } catch (NumberFormatException formatoDeData) {
            return null;
        }
    }

    // ---------------------------------------------------------------- leitura do getSchedule

    private static List<AgendaCaixa> interpretar(List<String> lote, Map<String, Object> resposta) {
        Map<String, Map<?, ?>> porCaixa = new HashMap<>();
        if (resposta != null && resposta.get("value") instanceof List<?> itens) {
            for (Object item : itens) {
                if (item instanceof Map<?, ?> agenda && agenda.get("scheduleId") instanceof String id) {
                    porCaixa.put(id.toLowerCase(Locale.ROOT), agenda);
                }
            }
        }

        List<AgendaCaixa> agendas = new ArrayList<>(lote.size());
        for (String caixa : lote) {
            Map<?, ?> agenda = porCaixa.get(caixa.toLowerCase(Locale.ROOT));
            agendas.add(agenda == null
                    ? new AgendaCaixa(caixa, Situacao.INDETERMINADA, null, List.of(),
                            "O Graph não devolveu a agenda desta caixa.")
                    : agendaDe(caixa, agenda));
        }
        return agendas;
    }

    private static AgendaCaixa agendaDe(String caixa, Map<?, ?> agenda) {
        String disponibilidade = agenda.get("availabilityView") instanceof String view ? view : null;
        List<Compromisso> compromissos = compromissosDe(agenda.get("scheduleItems"));

        if (agenda.get("error") instanceof Map<?, ?> erro) {
            Object mensagem = erro.get("message") != null ? erro.get("message") : erro.get("responseCode");
            return new AgendaCaixa(caixa, Situacao.INDETERMINADA, disponibilidade, compromissos,
                    mensagem == null ? "Erro ao consultar a caixa." : mensagem.toString());
        }

        boolean ocupada = compromissos.stream().anyMatch(Compromisso::bloqueiaASala)

                || (compromissos.isEmpty() && disponibilidade != null && disponibilidade.matches(".*[123].*"));
        boolean semCerteza = compromissos.stream().anyMatch(c -> "unknown".equals(c.status()))
                || (disponibilidade == null && compromissos.isEmpty());

        Situacao situacao = ocupada ? Situacao.OCUPADA : semCerteza ? Situacao.INDETERMINADA : Situacao.LIVRE;
        return new AgendaCaixa(caixa, situacao, disponibilidade, compromissos, null);
    }

    private static List<Compromisso> compromissosDe(Object scheduleItems) {
        if (!(scheduleItems instanceof List<?> itens)) {
            return List.of();
        }
        List<Compromisso> compromissos = new ArrayList<>();
        for (Object item : itens) {
            if (item instanceof Map<?, ?> compromisso) {
                LocalDateTime inicio = horario(compromisso.get("start"));
                LocalDateTime fim = horario(compromisso.get("end"));
                Object status = compromisso.get("status");
                if (inicio != null && fim != null) {
                    compromissos.add(new Compromisso(inicio, fim, status == null ? "unknown" : status.toString()));
                }
            }
        }
        return compromissos;
    }

    /** Lê {@code {"dateTime":"2027-01-04T09:00:00.0000000","timeZone":"..."}}, já no fuso pedido via Prefer. */
    private static LocalDateTime horario(Object dateTimeTimeZone) {
        if (dateTimeTimeZone instanceof Map<?, ?> mapa && mapa.get("dateTime") instanceof String texto) {
            return LocalDateTime.parse(texto);
        }
        return null;
    }

    // ---------------------------------------------------------------- token

    private String tokenDeAcesso(Authentication usuario) {
        String chave = GraphTokenStore.chaveDe(usuario);
        OAuth2AuthorizedClient cliente = chave == null ? null : store.buscar(chave).orElse(null);
        if (cliente == null) {
            throw new GraphSemAcessoException();
        }

        try {
            OAuth2AuthorizedClient renovado = renovador.authorize(
                    OAuth2AuthorizationContext.withAuthorizedClient(cliente).principal(usuario).build());
            if (renovado != null) {
                store.salvar(chave, renovado);
                cliente = renovado;
            }
        } catch (ClientAuthorizationException ex) {
            // Refresh token recusado (expirado, revogado ou consentimento retirado): só um novo login resolve.
            store.remover(chave);
            throw new GraphSemAcessoException();
        }
        return cliente.getAccessToken().getTokenValue();
    }
}
