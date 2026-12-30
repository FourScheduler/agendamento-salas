package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.port.out.CalendarProvider.AgendaCaixa;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Situacao;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Guarda por poucos segundos a agenda das salas em cada janela de tempo, para várias pessoas olhando a
 * mesma planta não gerarem uma consulta ao Graph cada. Só guarda respostas completas: se alguma sala
 * ficou indeterminada, a próxima consulta tenta de novo.
 */
@Component
public class CacheAgendas {

    private record Janela(LocalDateTime inicio, LocalDateTime fim) {
    }

    private record Entrada(Instant validade, Map<String, AgendaCaixa> agendas) {
    }

    private final Duration validade;
    private final Clock relogio;
    private final Map<Janela, Entrada> entradas = new ConcurrentHashMap<>();

    @Autowired
    public CacheAgendas(@Value("${app.salas.cache-segundos:30}") long segundos) {
        this(Duration.ofSeconds(segundos), Clock.systemDefaultZone());
    }

    CacheAgendas(Duration validade, Clock relogio) {
        this.validade = validade;
        this.relogio = relogio;
    }

    /** Devolve a agenda guardada da janela ou, se vencida ou ausente, a que {@code consulta} produzir. */
    public Map<String, AgendaCaixa> obter(
            LocalDateTime inicio, LocalDateTime fim, Supplier<Map<String, AgendaCaixa>> consulta
    ) {
        Instant agora = relogio.instant();
        Janela janela = new Janela(inicio, fim);

        Entrada guardada = entradas.get(janela);
        if (guardada != null && guardada.validade().isAfter(agora)) {
            return guardada.agendas();
        }

        Map<String, AgendaCaixa> agendas = Map.copyOf(consulta.get());
        if (!validade.isZero() && agendas.values().stream().noneMatch(a -> a.situacao() == Situacao.INDETERMINADA)) {
            entradas.values().removeIf(entrada -> !entrada.validade().isAfter(agora));
            entradas.put(janela, new Entrada(agora.plus(validade), agendas));
        }
        return agendas;
    }

    public void limpar() {
        entradas.clear();
    }
}
