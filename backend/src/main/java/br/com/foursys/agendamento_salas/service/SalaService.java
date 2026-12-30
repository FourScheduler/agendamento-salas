package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties.SalaCatalogo;
import br.com.foursys.agendamento_salas.dto.response.OcupacaoSalaResponse;
import br.com.foursys.agendamento_salas.dto.response.SalaResponse;
import br.com.foursys.agendamento_salas.exception.SalaInexistenteException;
import br.com.foursys.agendamento_salas.exception.ValidacaoBuscaException;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.AgendaCaixa;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Compromisso;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Situacao;
import br.com.foursys.agendamento_salas.security.Solicitante;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

@Service
public class SalaService {
    private static final int INTERVALO_BUSCA_MINUTOS = 15;
    private static final int INTERVALO_OCUPACOES_MINUTOS = 30;
    private static final LocalTime FIM_DO_DIA = LocalTime.of(23, 59);

    private final CatalogoSalas catalogoSalas;
    private final CalendarProvider calendarProvider;
    private final CacheAgendas cacheAgendas;

    public SalaService(CatalogoSalas catalogoSalas, CalendarProvider calendarProvider, CacheAgendas cacheAgendas) {
        this.catalogoSalas = catalogoSalas;
        this.calendarProvider = calendarProvider;
        this.cacheAgendas = cacheAgendas;
    }

    public List<SalaResponse> buscarSalasDisponiveisMicrosoft(
            Authentication autenticacao, LocalDate data, LocalTime inicio, LocalTime fim, Integer pessoas) {
        validar(data, inicio, fim, pessoas);
        Solicitante solicitante = Solicitante.de(autenticacao);
        if (Duration.between(inicio, fim).toMinutes() > 120 && !solicitante.admin()) {
            throw new ValidacaoBuscaException("A duração não pode ser maior que 2 horas.");
        }
        List<SalaCatalogo> candidatas = catalogoSalas.disponiveis().stream()
                .filter(sala -> sala.capacidade() == null || sala.capacidade() >= pessoas).toList();
        if (candidatas.isEmpty()) return List.of();
        Map<String, AgendaCaixa> agendas = agendasDaJanela(
                autenticacao, data.atTime(inicio), data.atTime(fim), INTERVALO_BUSCA_MINUTOS);
        return candidatas.stream()
                .filter(sala -> agendas.get(sala.email()) != null
                        && agendas.get(sala.email()).situacao() == Situacao.LIVRE)
                .sorted(Comparator.comparingInt((SalaCatalogo sala) ->
                        sala.capacidade() == null ? Integer.MAX_VALUE : sala.capacidade()))
                .map(sala -> new SalaResponse(sala.id(), sala.nome(), true,
                        sala.capacidade(), sala.localizacao(), sala.restrita())).toList();
    }

    /** Sala indeterminada é mostrada como ocupada o dia todo. */
    public List<OcupacaoSalaResponse> buscarOcupacoesMicrosoft(Authentication autenticacao, LocalDate data) {
        validarData(data);
        List<SalaCatalogo> salas = catalogoSalas.disponiveis();
        if (salas.isEmpty()) return List.of();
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
            agenda.compromissos().stream().filter(Compromisso::bloqueiaASala)
                    .map(compromisso -> recortarNoDia(sala.id(), compromisso, inicioDoDia, fimDoDia))
                    .flatMap(Optional::stream).forEach(ocupacoes::add);
        }
        return ocupacoes;
    }

    public SalaResponse buscarSalaDoCatalogo(Long id) {
        SalaCatalogo sala = catalogoSalas.porId(id).orElseThrow(SalaInexistenteException::new);
        return new SalaResponse(sala.id(), sala.nome(), sala.disponivel(),
                sala.capacidade(), sala.localizacao(), sala.restrita());
    }

    public void invalidarCacheDeDisponibilidade() {
        cacheAgendas.limpar();
    }

    private Map<String, AgendaCaixa> agendasDaJanela(
            Authentication autenticacao, LocalDateTime inicio, LocalDateTime fim, int intervaloMinutos) {
        return cacheAgendas.obter(inicio, fim, () -> {
            List<String> caixas = catalogoSalas.disponiveis().stream().map(SalaCatalogo::email).toList();
            Map<String, AgendaCaixa> porCaixa = new HashMap<>();
            calendarProvider.consultarDisponibilidade(autenticacao, caixas, inicio, fim, intervaloMinutos)
                    .forEach(agenda -> porCaixa.put(agenda.caixa(), agenda));
            return porCaixa;
        });
    }

    private Optional<OcupacaoSalaResponse> recortarNoDia(
            Long salaId, Compromisso compromisso, LocalDateTime inicioDoDia, LocalDateTime fimDoDia) {
        LocalDateTime inicio = compromisso.inicio().isBefore(inicioDoDia) ? inicioDoDia : compromisso.inicio();
        LocalDateTime fim = compromisso.fim().isAfter(fimDoDia) ? fimDoDia : compromisso.fim();
        if (!fim.isAfter(inicio)) return Optional.empty();
        LocalTime horaFim = fim.equals(fimDoDia) ? FIM_DO_DIA : fim.toLocalTime();
        return Optional.of(new OcupacaoSalaResponse(salaId, inicio.toLocalTime(), horaFim));
    }

    private void validar(LocalDate data, LocalTime inicio, LocalTime fim, Integer pessoas) {
        if (pessoas == null || pessoas < 1) {
            throw new ValidacaoBuscaException("A quantidade de pessoas deve ser ao menos 1.");
        }
        validarData(data);
        if (inicio == null) throw new ValidacaoBuscaException("Informe o horário inicial da reserva.");
        if (fim == null) throw new ValidacaoBuscaException("Informe o horário final ou a duração da reserva.");
        if (!fim.isAfter(inicio)) throw new ValidacaoBuscaException("O horário final deve ser posterior ao horário inicial.");
    }

    private void validarData(LocalDate data) {
        if (data == null || data.isBefore(LocalDate.now())) {
            throw new ValidacaoBuscaException("A data não pode estar no passado.");
        }
        if (data.getDayOfWeek() == DayOfWeek.SATURDAY || data.getDayOfWeek() == DayOfWeek.SUNDAY) {
            throw new ValidacaoBuscaException("Agendamentos são permitidos apenas de segunda a sexta.");
        }
    }
}
