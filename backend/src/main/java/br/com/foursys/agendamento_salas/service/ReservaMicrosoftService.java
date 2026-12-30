package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties.SalaCatalogo;
import br.com.foursys.agendamento_salas.dto.request.CriarAgendamentoRequest;
import br.com.foursys.agendamento_salas.dto.response.ConfirmacaoReservaResponse;
import br.com.foursys.agendamento_salas.dto.response.ReservaResponse;
import br.com.foursys.agendamento_salas.dto.response.SalaResponse;
import br.com.foursys.agendamento_salas.dto.response.UsuarioResponse;
import br.com.foursys.agendamento_salas.enums.StatusAgendamento;
import br.com.foursys.agendamento_salas.exception.AgendamentoInexistenteException;
import br.com.foursys.agendamento_salas.exception.CapacidadeNaoSuportadaException;
import br.com.foursys.agendamento_salas.exception.HorarioAgendamentoInvalidoException;
import br.com.foursys.agendamento_salas.exception.SalaIndisponivelException;
import br.com.foursys.agendamento_salas.exception.SalaInexistenteException;
import br.com.foursys.agendamento_salas.exception.UsuarioSemPermissaoException;
import br.com.foursys.agendamento_salas.exception.ValidacaoBuscaException;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.AgendaCaixa;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Convidado;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Evento;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Situacao;
import br.com.foursys.agendamento_salas.security.Solicitante;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.LinkedHashMap;

import java.util.Set;
import java.util.UUID;

/**
 * Reservas de sala no calendário corporativo (Exchange, via Microsoft Graph), sem banco de dados.
 * Cada reserva é UM evento na agenda de quem reservou, com as salas convidadas como recurso: a reserva
 * só vale quando a caixa da sala aceita o convite.
 *
 * A identidade e a auditoria das operações vêm do usuário Microsoft autenticado.

 */
@Service
public class ReservaMicrosoftService {

    private static final Logger log = LoggerFactory.getLogger(ReservaMicrosoftService.class);

    private static final int INTERVALO_CONSULTA_MINUTOS = 15;
    private static final int DURACAO_MAXIMA_USER_MINUTOS = 120;
    private static final String ASSUNTO_PADRAO = "Reserva de sala";
    /** Janela padrão da listagem quando o pedido não informa datas. */
    private static final int DIAS_PASSADOS_PADRAO = 30;
    private static final int DIAS_FUTUROS_PADRAO = 180;

    /** Pausa entre as leituras da resposta das salas; separada para os testes não dormirem. */
    @FunctionalInterface
    interface Pausa {
        void aguardar(Duration duracao) throws InterruptedException;
    }

    private final CalendarProvider calendario;
    private final CatalogoSalas catalogoSalas;
    private final SalaService salaService;
    private final int tentativasDeResposta;
    private final Duration esperaEntreTentativas;
    private final Pausa pausa;

    @Autowired
    public ReservaMicrosoftService(
            CalendarProvider calendario,
            CatalogoSalas catalogoSalas,
            SalaService salaService,
            @Value("${app.reservas.tentativas-resposta:5}") int tentativasDeResposta,
            @Value("${app.reservas.espera-resposta-ms:1000}") long esperaRespostaMs
    ) {
        this(calendario, catalogoSalas, salaService, tentativasDeResposta,
                Duration.ofMillis(esperaRespostaMs), duracao -> Thread.sleep(duracao));
    }

    /** Usado nos testes, para trocar a pausa real por um registro. */
    ReservaMicrosoftService(
            CalendarProvider calendario, CatalogoSalas catalogoSalas, SalaService salaService,
            int tentativasDeResposta, Duration esperaEntreTentativas, Pausa pausa
    ) {
        this.calendario = calendario;
        this.catalogoSalas = catalogoSalas;
        this.salaService = salaService;
        this.tentativasDeResposta = Math.max(1, tentativasDeResposta);
        this.esperaEntreTentativas = esperaEntreTentativas;
        this.pausa = pausa;
    }

    // ---------------------------------------------------------------- criar

    public ConfirmacaoReservaResponse criar(Authentication autenticacao, CriarAgendamentoRequest pedido) {
        Solicitante solicitante = Solicitante.de(autenticacao);

        List<Long> salaIds = extrairIdSalas(pedido);
        if (pedido.usuarioIdSolicitante() != null) {
            if (!solicitante.admin()) {
                throw new UsuarioSemPermissaoException();
            }
            throw new ValidacaoBuscaException(
                    "Reservar em nome de outra pessoa ainda não está disponível com o calendário Microsoft.");
        }
        if (!solicitante.admin() && salaIds.size() > 1) {
            throw new UsuarioSemPermissaoException();
        }
        validarData(pedido.data());
        if (pedido.qntdPessoas() == null || pedido.qntdPessoas() < 1) {
            throw new ValidacaoBuscaException("A quantidade de pessoas deve ser ao menos 1.");
        }
        validarHorario(pedido.horaInicio(), pedido.horaFim());

        List<SalaCatalogo> salas = salaIds.stream()
                .sorted()
                .map(id -> catalogoSalas.porId(id).orElseThrow(SalaInexistenteException::new))
                .toList();

        if (!solicitante.admin()
                && Duration.between(pedido.horaInicio(), pedido.horaFim()).toMinutes() > DURACAO_MAXIMA_USER_MINUTOS) {
            throw new ValidacaoBuscaException("A duração não pode ser maior que 2 horas.");
        }
        if (!solicitante.admin() && salas.stream().anyMatch(SalaCatalogo::restrita)) {
            throw new UsuarioSemPermissaoException();
        }
        validarCapacidade(pedido.qntdPessoas(), salas);
        if (salas.stream().anyMatch(sala -> !sala.disponivel())) {
            throw new SalaIndisponivelException();
        }

        LocalDateTime inicio = pedido.data().atTime(pedido.horaInicio());
        LocalDateTime fim = pedido.data().atTime(pedido.horaFim());
        List<String> caixas = salas.stream().map(SalaCatalogo::email).toList();

        List<String> participantes = validarParticipantes(pedido.participantes(), caixas, solicitante.email());
        Evento evento = eventoDaReserva(autenticacao, solicitante, salas, caixas, inicio, fim,
                pedido.titulo(), participantes);

        StatusAgendamento status = aguardarRespostaDasSalas(autenticacao, evento.id(), caixas);
        salaService.invalidarCacheDeDisponibilidade();

        log.info("auditoria=CRIACAO usuario={} eventoId={} salas={} inicio={} status={}",
                solicitante.chave(), evento.id(), salaIds, inicio, status);

        return confirmacao(evento.id(), salas, pedido, status, solicitante);
    }

    /**
     * Reconsulta a disponibilidade (sem cache) e cria o evento. Se alguma sala já estiver ocupada por um
     * evento idêntico do próprio solicitante, trata-se de uma repetição do mesmo pedido: devolve o evento
     * existente em vez de acusar conflito ou duplicar.
     */
    private static List<String> validarParticipantes(List<String> emails, List<String> caixas, String organizador) {
        if (emails == null || emails.isEmpty()) return List.of();
        if (emails.size() > 30) throw new ValidacaoBuscaException("Informe no máximo 30 participantes.");
        Map<String, String> unicos = new LinkedHashMap<>();
        for (String email : emails) {
            if (email == null || !email.trim().matches("^[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]+$")) {
                throw new ValidacaoBuscaException("Informe endereços de participantes válidos.");
            }
            String normalizado = email.trim().toLowerCase(Locale.ROOT);
            if (normalizado.equalsIgnoreCase(organizador) || caixas.stream().anyMatch(c -> c.equalsIgnoreCase(normalizado))) {
                throw new ValidacaoBuscaException("O organizador e as salas não podem ser convidados como participantes.");
            }
            unicos.putIfAbsent(normalizado, email.trim());
        }
        return List.copyOf(unicos.values());
    }

    private Evento eventoDaReserva(

            Authentication autenticacao, Solicitante solicitante, List<SalaCatalogo> salas,
            List<String> caixas, LocalDateTime inicio, LocalDateTime fim, String titulo, List<String> participantes

    ) {
        List<AgendaCaixa> agendas = calendario.consultarDisponibilidade(
                autenticacao, caixas, inicio, fim, INTERVALO_CONSULTA_MINUTOS);
        boolean algumaNaoLivre = caixas.stream().anyMatch(caixa -> agendas.stream()
                .noneMatch(agenda -> agenda.caixa().equalsIgnoreCase(caixa) && agenda.situacao() == Situacao.LIVRE));

        if (algumaNaoLivre) {
            Evento repetido = eventoIdenticoDoSolicitante(autenticacao, caixas, inicio, fim);
            if (repetido != null) {
                return repetido;
            }
            throw new SalaIndisponivelException();
        }

        String assunto = titulo == null || titulo.isBlank() ? ASSUNTO_PADRAO : titulo.trim();
        Map<String, Object> criado = calendario.criarEvento(
                autenticacao, caixas, participantes, assunto, inicio, fim,

                transactionId(solicitante, salas, inicio, fim));
        Evento evento = Evento.de(criado);
        if (evento.id() == null) {
            throw new IllegalStateException("O Graph criou o evento sem devolver o id.");
        }
        return evento;
    }

    private Evento eventoIdenticoDoSolicitante(
            Authentication autenticacao, List<String> caixas, LocalDateTime inicio, LocalDateTime fim
    ) {
        Set<String> esperadas = new HashSet<>();
        caixas.forEach(caixa -> esperadas.add(caixa.toLowerCase()));

        for (Evento evento : calendario.listarEventos(autenticacao, inicio, fim)) {
            Set<String> recursos = new HashSet<>();
            evento.convidados().stream().filter(Convidado::recurso)
                    .forEach(c -> recursos.add(c.email().toLowerCase()));
            if (!evento.cancelado() && inicio.equals(evento.inicio()) && fim.equals(evento.fim())
                    && recursos.equals(esperadas)
                    && recursos.stream().noneMatch(caixa -> evento.convidados().stream()
                            .anyMatch(c -> c.email().equalsIgnoreCase(caixa)
                                    && "declined".equalsIgnoreCase(c.resposta())))) {

                return evento;
            }
        }
        return null;
    }

    /**
     * Lê a resposta das salas por alguns segundos. Todas aceitaram: CONFIRMADO. Alguma recusou: apaga o
     * evento e lança conflito. Sem resposta a tempo (ou falha ao ler): AGUARDANDO_CONFIRMACAO.
     */
    private StatusAgendamento aguardarRespostaDasSalas(
            Authentication autenticacao, String eventoId, List<String> caixas
    ) {
        for (int tentativa = 1; tentativa <= tentativasDeResposta; tentativa++) {
            try {
                Evento evento = Evento.de(calendario.consultarEvento(autenticacao, eventoId));
                List<Convidado> salas = evento.convidados().stream()
                        .filter(c -> caixas.stream().anyMatch(caixa -> caixa.equalsIgnoreCase(c.email())))
                        .toList();

                if (salas.stream().anyMatch(c -> "declined".equalsIgnoreCase(c.resposta()))) {
                    desfazerEvento(autenticacao, eventoId);
                    throw new SalaIndisponivelException();
                }
                if (!salas.isEmpty() && salas.size() == caixas.size()
                        && salas.stream().allMatch(c -> "accepted".equalsIgnoreCase(c.resposta()))) {
                    return StatusAgendamento.CONFIRMADO;
                }
            } catch (SalaIndisponivelException conflito) {
                throw conflito;
            } catch (RuntimeException falha) {
                log.warn("Não foi possível ler a resposta das salas (evento mantido como pendente): {}",
                        falha.getMessage());
                return StatusAgendamento.AGUARDANDO_CONFIRMACAO;
            }
            if (tentativa < tentativasDeResposta && !dormir()) {
                break;
            }
        }
        return StatusAgendamento.AGUARDANDO_CONFIRMACAO;
    }

    private boolean dormir() {
        try {
            pausa.aguardar(esperaEntreTentativas);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void desfazerEvento(Authentication autenticacao, String eventoId) {
        try {
            calendario.cancelarEvento(autenticacao, eventoId);
        } catch (RuntimeException falha) {
            log.warn("Sala recusou a reserva, mas o evento {} não pôde ser apagado: {}", eventoId, falha.getMessage());
        }
        salaService.invalidarCacheDeDisponibilidade();
    }

    /** Mesmo solicitante, salas e horário geram o mesmo identificador: repetir o pedido não duplica o evento. */
    static String transactionId(Solicitante solicitante, List<SalaCatalogo> salas, LocalDateTime inicio, LocalDateTime fim) {
        String ids = salas.stream().map(SalaCatalogo::id).sorted().map(String::valueOf)
                .reduce((a, b) -> a + "," + b).orElse("");
        String chave = solicitante.chave() + "|" + ids + "|" + inicio + "|" + fim;
        return "agsalas-" + UUID.nameUUIDFromBytes(chave.getBytes(StandardCharsets.UTF_8));
    }

    // ---------------------------------------------------------------- cancelar

    /**
     * Apaga o evento da agenda do solicitante. Só aceita eventos que reservem salas do catálogo, para
     * este endpoint não apagar outros compromissos da agenda. Evento que não existe na agenda dele
     * (inclusive de outra pessoa) responde como inexistente.
     */
    public void cancelar(Authentication autenticacao, String eventoId) {
        Solicitante solicitante = Solicitante.de(autenticacao);

        if (eventoId == null || eventoId.isBlank()) {
            throw new AgendamentoInexistenteException();
        }

        try {
            Evento evento = Evento.de(calendario.consultarEvento(autenticacao, eventoId));
            boolean reservaDeSala = evento.convidados().stream()
                    .anyMatch(c -> c.recurso() && catalogoSalas.porEmail(c.email()).isPresent());
            if (!reservaDeSala) {
                throw new AgendamentoInexistenteException();
            }
            calendario.cancelarEvento(autenticacao, eventoId);
            log.info("auditoria=CANCELAMENTO usuario={} eventoId={}", solicitante.chave(), eventoId);
        } catch (HttpClientErrorException.NotFound ex) {

            throw new AgendamentoInexistenteException();
        } catch (HttpClientErrorException.Forbidden ex) {
            throw new UsuarioSemPermissaoException();
        }
        salaService.invalidarCacheDeDisponibilidade();
    }

    // ---------------------------------------------------------------- listar

    /**
     * Reservas da agenda do solicitante: eventos com alguma sala do catálogo como convidada. Uma linha
     * por sala. Com o calendário Microsoft só se enxerga a própria agenda, então {@code todosUsuarios}
     * não é suportado.
     */
    public List<ReservaResponse> listar(
            Authentication autenticacao, LocalDate dataInicio, LocalDate dataFinal,
            StatusAgendamento status, boolean todosUsuarios
    ) {
        Solicitante solicitante = Solicitante.de(autenticacao);
        if (todosUsuarios) {
            if (!solicitante.admin()) {
                throw new UsuarioSemPermissaoException();
            }
            throw new ValidacaoBuscaException(
                    "Com o calendário Microsoft só é possível listar as reservas do próprio usuário.");
        }

        LocalDate de = dataInicio != null ? dataInicio : LocalDate.now().minusDays(DIAS_PASSADOS_PADRAO);
        LocalDate ate = dataFinal != null ? dataFinal : LocalDate.now().plusDays(DIAS_FUTUROS_PADRAO);
        if (ate.isBefore(de)) {
            throw new ValidacaoBuscaException("A data final não pode ser anterior à data inicial.");
        }

        UsuarioResponse dono = new UsuarioResponse(null, solicitante.email(), solicitante.nome(), solicitante.perfil());
        List<ReservaResponse> reservas = new ArrayList<>();
        for (Evento evento : calendario.listarEventos(autenticacao, de.atStartOfDay(), ate.plusDays(1).atStartOfDay())) {
            if (evento.id() == null || evento.inicio() == null || evento.fim() == null) {
                continue;
            }
            // A resposta da sala pode chegar depois da criação. Reconciliar na consulta feita pelo usuário
            // remove o convite recusado da agenda dele, sem tocar em eventos criados fora da aplicação.
            if (evento.transactionId() != null && evento.transactionId().startsWith("agsalas-")
                    && !evento.cancelado() && evento.convidados().stream().anyMatch(c -> c.recurso()
                    && catalogoSalas.porEmail(c.email()).isPresent()
                    && "declined".equalsIgnoreCase(c.resposta()))) {
                try {
                    calendario.cancelarEvento(autenticacao, evento.id());
                    salaService.invalidarCacheDeDisponibilidade();
                    log.info("auditoria=RECONCILIACAO_RECUSA usuario={} eventoId={}", solicitante.chave(), evento.id());
                    continue;
                } catch (RuntimeException falha) {
                    log.warn("Não foi possível apagar o evento recusado {} da agenda de {}: {}",
                            evento.id(), solicitante.chave(), falha.getMessage());
                    // Mantém o evento visível: a próxima consulta poderá tentar de novo.
                }
            }
            for (Convidado convidado : evento.convidados()) {

                if (!convidado.recurso()) {
                    continue;
                }
                catalogoSalas.porEmail(convidado.email()).ifPresent(sala -> {
                    StatusAgendamento statusDaSala = statusDe(evento, convidado);
                    if (status == null || status == statusDaSala) {
                        reservas.add(new ReservaResponse(
                                evento.id(), salaResponse(sala), evento.inicio().toLocalDate(), evento.criadoEm(),
                                evento.inicio().toLocalTime(), evento.fim().toLocalTime(), null,
                                evento.assunto(), dono, statusDaSala));
                    }
                });
            }
        }
        reservas.sort(Comparator.comparing((ReservaResponse r) -> r.dataAgendamento())
                .thenComparing(ReservaResponse::horaInicio)
                .thenComparing(r -> r.salaId().id()));
        return reservas;
    }

    private static StatusAgendamento statusDe(Evento evento, Convidado sala) {
        if (evento.cancelado() || "declined".equalsIgnoreCase(sala.resposta())) {
            return StatusAgendamento.CANCELADO;
        }
        return "accepted".equalsIgnoreCase(sala.resposta())
                ? StatusAgendamento.CONFIRMADO
                : StatusAgendamento.AGUARDANDO_CONFIRMACAO;
    }

    // ---------------------------------------------------------------- validações e respostas

    private static List<Long> extrairIdSalas(CriarAgendamentoRequest pedido) {
        if (pedido == null || pedido.salaId() == null || pedido.salaId().isEmpty()
                || pedido.salaId().stream().anyMatch(sala -> sala == null || sala.id() == null)) {
            throw new ValidacaoBuscaException("Informe ao menos uma sala válida para o agendamento.");
        }
        List<Long> ids = pedido.salaId().stream().map(CriarAgendamentoRequest.SalaRef::id).toList();
        if (ids.size() != ids.stream().distinct().count()) {
            throw new ValidacaoBuscaException("Não informe a mesma sala mais de uma vez.");
        }
        return ids;
    }

    private static void validarData(LocalDate data) {
        if (data == null || data.isBefore(LocalDate.now())) {
            throw new ValidacaoBuscaException("A data não pode estar no passado.");
        }
        if (data.getDayOfWeek() == DayOfWeek.SATURDAY || data.getDayOfWeek() == DayOfWeek.SUNDAY) {
            throw new ValidacaoBuscaException("Agendamentos são permitidos apenas de segunda a sexta.");
        }
    }

    private static void validarHorario(LocalTime inicio, LocalTime fim) {
        if (inicio == null || fim == null || !fim.isAfter(inicio)) {
            throw new HorarioAgendamentoInvalidoException();
        }
    }

    /** Sala sem capacidade definida não limita as pessoas. */
    private static void validarCapacidade(int pessoas, List<SalaCatalogo> salas) {
        if (salas.stream().anyMatch(sala -> sala.capacidade() == null)) {
            return;
        }
        long total = salas.stream().mapToLong(SalaCatalogo::capacidade).sum();
        if (pessoas > total) {
            throw new CapacidadeNaoSuportadaException();
        }
    }

    private static SalaResponse salaResponse(SalaCatalogo sala) {
        return new SalaResponse(
                sala.id(), sala.nome(), sala.disponivel(), sala.capacidade(), sala.localizacao(), sala.restrita());
    }

    private static ConfirmacaoReservaResponse confirmacao(
            String eventoId, List<SalaCatalogo> salas, CriarAgendamentoRequest pedido,
            StatusAgendamento status, Solicitante solicitante
    ) {
        List<ConfirmacaoReservaResponse.ReservaCriada> criadas = salas.stream()
                .map(sala -> new ConfirmacaoReservaResponse.ReservaCriada(eventoId, salaResponse(sala)))
                .toList();
        return new ConfirmacaoReservaResponse(
                eventoId, salaResponse(salas.get(0)), pedido.horaInicio(), pedido.horaFim(), status,
                new UsuarioResponse(null, solicitante.email(), solicitante.nome(), solicitante.perfil()),
                criadas);
    }
}
