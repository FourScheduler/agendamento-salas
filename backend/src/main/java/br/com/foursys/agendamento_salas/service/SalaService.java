package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties.SalaCatalogo;
import br.com.foursys.agendamento_salas.domain.Sala;

import br.com.foursys.agendamento_salas.domain.Usuario;
import br.com.foursys.agendamento_salas.dto.request.CriarSalaRequest;
import br.com.foursys.agendamento_salas.dto.response.OcupacaoSalaResponse;
import br.com.foursys.agendamento_salas.dto.response.SalaResponse;
import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import br.com.foursys.agendamento_salas.exception.SalaInexistenteException;
import br.com.foursys.agendamento_salas.exception.SalaJaExisteException;
import br.com.foursys.agendamento_salas.exception.UsuarioInexistenteException;
import br.com.foursys.agendamento_salas.exception.ValidacaoBuscaException;
import br.com.foursys.agendamento_salas.mapper.SalaMapper;
import br.com.foursys.agendamento_salas.port.out.AgendamentoRepositoryPort;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.AgendaCaixa;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Compromisso;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Situacao;
import br.com.foursys.agendamento_salas.security.Solicitante;

import org.springframework.security.core.Authentication;

import br.com.foursys.agendamento_salas.port.out.SalaRepositoryPort;
import br.com.foursys.agendamento_salas.port.out.UsuarioRepositoryPort;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.time.DayOfWeek;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Service
public class SalaService {
    private static final int INTERVALO_BUSCA_MINUTOS = 15;
    private static final int INTERVALO_OCUPACOES_MINUTOS = 30;
    /** A API devolve horas sem fração; o dia termina às 23:59. */
    private static final LocalTime FIM_DO_DIA = LocalTime.of(23, 59);


    private final SalaRepositoryPort salaRepositoryPort;
    private final SalaMapper salaMapper;
    private final UsuarioRepositoryPort usuarioRepositoryPort;
    private final AgendamentoRepositoryPort agendamentoRepositoryPort;
    private final CatalogoSalas catalogoSalas;
    private final CalendarProvider calendarProvider;
    private final CacheAgendas cacheAgendas;

    public SalaService(
            SalaRepositoryPort salaRepositoryPort,
            SalaMapper salaMapper,
            UsuarioRepositoryPort usuarioRepositoryPort,
            AgendamentoRepositoryPort agendamentoRepositoryPort,
            CatalogoSalas catalogoSalas,
            CalendarProvider calendarProvider,
            CacheAgendas cacheAgendas
    ) {
        this.salaRepositoryPort = salaRepositoryPort;
        this.salaMapper = salaMapper;
        this.usuarioRepositoryPort = usuarioRepositoryPort;
        this.agendamentoRepositoryPort = agendamentoRepositoryPort;
        this.catalogoSalas = catalogoSalas;
        this.calendarProvider = calendarProvider;
        this.cacheAgendas = cacheAgendas;
    }



    public SalaResponse criar(CriarSalaRequest request){
        String nomeNormalizado = normalizarNome(request.nome());

        if (salaRepositoryPort.existsByNomeIgnoreCase(nomeNormalizado)){
            throw new SalaJaExisteException();
        }

        Sala sala = Sala.builder()
                .nome(nomeNormalizado)
                .disponivel(true)
                .capacidade(request.capacidade())
                .localizacao(request.localizacao())
                .build();

        Sala salaSalva = salaRepositoryPort.salvar(sala);

        return salaMapper.entityToResponse(salaSalva);

    }


    public Sala buscarPorId(Long id){
        return salaRepositoryPort.buscarPorId(id).orElseThrow(SalaInexistenteException::new);
    }

    public List<SalaResponse> listarSalas(){
        return salaRepositoryPort.buscarTodas()
                .stream()
                .map(salaMapper::entityToResponse)
                .toList();
    }


    public List<SalaResponse> buscarSalasDisponiveis(
            LocalDate data,
            LocalTime inicio,
            LocalTime fim,
            Integer pessoas,
            String email
    ) {
        return buscarSalasDisponiveis(
                data, inicio, fim, pessoas, null, email
        );
    }

    public List<SalaResponse> buscarSalasDisponiveis(
            LocalDate data,
            LocalTime inicio,
            LocalTime fim,
            Integer pessoas,
            String localizacao,
            String email
    ) {
        return buscarDisponiveis(data, inicio, fim, pessoas, localizacao, email, null);
    }

    /**
     * Busca pelo calendário corporativo (Graph), sem banco: o perfil vem do token do solicitante e a
     * disponibilidade vem do Exchange, em uma única consulta para todas as salas do catálogo.
     * Sala que o Graph não conseguiu consultar fica de fora: indeterminada nunca vale como livre.
     */
    public List<SalaResponse> buscarSalasDisponiveisMicrosoft(
            Authentication autenticacao, LocalDate data, LocalTime inicio, LocalTime fim, Integer pessoas
    ) {
        validar(data, inicio, fim, pessoas);
        Solicitante solicitante = Solicitante.de(autenticacao);

        if (calcularDuracao(inicio, fim) > 120 && !solicitante.admin()) {
            throw new ValidacaoBuscaException("A duração não pode ser maior que 2 horas.");
        }

        List<SalaCatalogo> candidatas = catalogoSalas.disponiveis().stream()
                .filter(sala -> sala.capacidade() == null || sala.capacidade() >= pessoas)
                .toList();
        if (candidatas.isEmpty()) {
            return List.of();
        }

        Map<String, AgendaCaixa> agendas = agendasDaJanela(
                autenticacao, data.atTime(inicio), data.atTime(fim), INTERVALO_BUSCA_MINUTOS);


        return candidatas.stream()
                .filter(sala -> agendas.get(sala.email()) != null
                        && agendas.get(sala.email()).situacao() == Situacao.LIVRE)
                .sorted(Comparator
                        .comparingInt((SalaCatalogo sala) -> pontuacaoLocalizacao(sala.localizacao(), null))
                        .thenComparingInt(sala -> sala.capacidade() == null
                                ? Integer.MAX_VALUE
                                : sala.capacidade()))
                .map(sala -> new SalaResponse(
                        sala.id(), sala.nome(), true, sala.capacidade(), sala.localizacao(), sala.restrita()))
                .toList();
    }

    /**
     * Ocupações do dia pelo Graph. Sala que não pôde ser consultada vem ocupada o dia todo, para a
     * planta não mostrá-la como livre.
     */
    public List<OcupacaoSalaResponse> buscarOcupacoesMicrosoft(Authentication autenticacao, LocalDate data) {
        validarData(data);

        List<SalaCatalogo> salas = catalogoSalas.disponiveis();
        if (salas.isEmpty()) {
            return List.of();
        }

        LocalDateTime inicioDoDia = data.atStartOfDay();
        LocalDateTime fimDoDia = data.plusDays(1).atStartOfDay();
        Map<String, AgendaCaixa> agendas = agendasDaJanela(
                autenticacao, inicioDoDia, fimDoDia, INTERVALO_OCUPACOES_MINUTOS);


        List<OcupacaoSalaResponse> ocupacoes = new ArrayList<>();
        for (SalaCatalogo sala : salas) {
            AgendaCaixa agenda = agendas.get(sala.email());
            if (agenda == null || agenda.situacao() == Situacao.INDETERMINADA) {
                ocupacoes.add(new OcupacaoSalaResponse(sala.id(), LocalTime.MIN, FIM_DO_DIA));
                continue;
            }
            agenda.compromissos().stream()
                    .filter(Compromisso::bloqueiaASala)
                    .map(compromisso -> recortarNoDia(sala.id(), compromisso, inicioDoDia, fimDoDia))
                    .flatMap(Optional::stream)
                    .forEach(ocupacoes::add);
        }
        return ocupacoes;
    }

    /** Dados de uma sala do catálogo (sem banco); sala sem caixa de e-mail também existe, só não é reservável. */
    public SalaResponse buscarSalaDoCatalogo(Long id) {
        SalaCatalogo sala = catalogoSalas.porId(id).orElseThrow(SalaInexistenteException::new);
        return new SalaResponse(
                sala.id(), sala.nome(), sala.disponivel(), sala.capacidade(), sala.localizacao(), sala.restrita());
    }

    /** Descarta as consultas guardadas; chamado após criar ou cancelar uma reserva. */

    public void invalidarCacheDeDisponibilidade() {
        cacheAgendas.limpar();
    }

    /** Consulta sempre todas as caixas do catálogo, para o cache da janela servir a qualquer busca. */
    private Map<String, AgendaCaixa> agendasDaJanela(
            Authentication autenticacao, LocalDateTime inicio, LocalDateTime fim, int intervaloMinutos
    ) {
        return cacheAgendas.obter(inicio, fim, () -> {
            List<String> caixas = catalogoSalas.disponiveis().stream().map(SalaCatalogo::email).toList();

            Map<String, AgendaCaixa> porCaixa = new HashMap<>();
            calendarProvider.consultarDisponibilidade(autenticacao, caixas, inicio, fim, intervaloMinutos)
                    .forEach(agenda -> porCaixa.put(agenda.caixa(), agenda));
            return porCaixa;
        });
    }

    private Optional<OcupacaoSalaResponse> recortarNoDia(
            Long salaId, Compromisso compromisso, LocalDateTime inicioDoDia, LocalDateTime fimDoDia
    ) {
        LocalDateTime inicio = compromisso.inicio().isBefore(inicioDoDia) ? inicioDoDia : compromisso.inicio();
        LocalDateTime fim = compromisso.fim().isAfter(fimDoDia) ? fimDoDia : compromisso.fim();
        if (!fim.isAfter(inicio)) {
            return Optional.empty();
        }
        LocalTime horaFim = fim.equals(fimDoDia) ? FIM_DO_DIA : fim.toLocalTime();
        return Optional.of(new OcupacaoSalaResponse(salaId, inicio.toLocalTime(), horaFim));
    }


    private List<SalaResponse> buscarDisponiveis(
            LocalDate data, LocalTime inicio, LocalTime fim, Integer pessoas,
            String localizacao, String email, PerfilUsuario perfilMicrosoft
    ) {
        validar(data, inicio, fim, pessoas);

        if (calcularDuracao(inicio, fim) > 120
                && (perfilMicrosoft == null ? perfilDoUsuario(email) : perfilMicrosoft) == PerfilUsuario.USER) {

            throw new ValidacaoBuscaException(
                    "A duração não pode ser maior que 2 horas."
            );
        }

        return salaRepositoryPort
                .buscarDisoniveis(data, inicio, fim, pessoas)
                .stream()
                .sorted(
                        Comparator
                                .comparingInt((Sala sala) ->
                                        pontuacaoLocalizacao(
                                                sala.getLocalizacao(),
                                                localizacao
                                        )
                                )
                                .thenComparingInt(
                                        sala -> sala.getCapacidade() == null
                                                ? Integer.MAX_VALUE
                                                : sala.getCapacidade()
                                )
                )

                .map(salaMapper::entityToResponse)
                .toList();
    }

    /**
     * Ocupações confirmadas de uma data. A planta usa a lista para informar,
     * em cada sala, o próximo horário em que ela fica livre.
     */
    public List<OcupacaoSalaResponse> buscarOcupacoes(LocalDate data) {
        validarData(data);

        return agendamentoRepositoryPort.buscarPorData(data).stream()
                .map(agendamento -> new OcupacaoSalaResponse(
                        agendamento.getSalaId().getId(),
                        agendamento.getHoraInicio(),
                        agendamento.getHoraFim()
                ))
                .toList();
    }

    private int pontuacaoLocalizacao(
            String localizacaoSala,
            String localizacaoDesejada
    ) {
        if (localizacaoDesejada == null
                || localizacaoDesejada.isBlank()) {
            return 0;
        }

        if (localizacaoSala == null || localizacaoSala.isBlank()) {
            return 2;
        }

        String sala = normalizarLocalizacao(localizacaoSala);
        String desejada = normalizarLocalizacao(localizacaoDesejada);

        if (sala.equals(desejada)) {
            return 0;
        }

        if (sala.contains(desejada) || desejada.contains(sala)) {
            return 1;
        }

        return 2;
    }

    private String normalizarLocalizacao(String localizacao) {
        return Normalizer.normalize(
                        localizacao.trim(),
                        Normalizer.Form.NFD
                )
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
    }


    private String normalizarNome(String nome) {
        return nome.trim().replaceAll("\\s+", " ");
    }

    private void validar(LocalDate data, LocalTime inicio, LocalTime fim, Integer pessoas) {
        if (pessoas == null || pessoas < 1) {
            throw new ValidacaoBuscaException("A quantidade de pessoas deve ser ao menos 1.");
        }
        validarData(data);
        if (inicio == null) {
            throw new ValidacaoBuscaException("Informe o horário inicial da reserva.");
        }
        if (fim == null) {
            throw new ValidacaoBuscaException("Informe o horário final ou a duração da reserva.");
        }
        if (!fim.isAfter(inicio)) {
            throw new ValidacaoBuscaException("O horário final deve ser posterior ao horário inicial.");
        }
    }

    private void validarData(LocalDate data) {
        if (data == null || data.isBefore(LocalDate.now())) {
            throw new ValidacaoBuscaException("A data não pode estar no passado.");
        }
        if (data.getDayOfWeek() == DayOfWeek.SATURDAY || data.getDayOfWeek() == DayOfWeek.SUNDAY) {
            throw new ValidacaoBuscaException("Agendamentos são permitidos apenas de segunda a sexta.");
        }
    }

    private PerfilUsuario perfilDoUsuario(String email) {
        // Busca anônima: aplica o limite de duração do usuário comum sem consultar o banco.
        if (email == null || email.isBlank()) {
            return PerfilUsuario.USER;
        }

        Usuario usuario = usuarioRepositoryPort.buscarUsuarioEmail(email)
                .orElseThrow(UsuarioInexistenteException::new);

        return usuario.getPerfilUsuario();
    }

    public long calcularDuracao(LocalTime inicio, LocalTime fim) {
        return Duration.between(inicio, fim).toMinutes();
    }
}
