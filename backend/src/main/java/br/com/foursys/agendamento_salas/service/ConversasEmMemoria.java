package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.domain.ConversaAgendamento;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Guarda as conversas do assistente na memória, com validade que se renova a cada uso.
 * Ao reiniciar o backend (ou se a validade passar) a conversa some e o assistente começa outra.
 *
 * <p>Os identificadores são sorteados (não sequenciais) e ficam abaixo de 2^53, para o navegador
 * representá-los sem perda como número.
 */
@Component
public class ConversasEmMemoria {

    private static final long LIMITE_ID = (1L << 53) - 1;

    private record Entrada(ConversaAgendamento conversa, Instant expiraEm) {
    }

    private final Map<Long, Entrada> conversas = new ConcurrentHashMap<>();
    private final SecureRandom aleatorio = new SecureRandom();
    private final Duration validade;
    private final Clock relogio;

    @Autowired
    public ConversasEmMemoria(@Value("${app.assistente.conversa-minutos:30}") long validadeMinutos) {
        this(Duration.ofMinutes(validadeMinutos), Clock.systemUTC());
    }

    public ConversasEmMemoria(Duration validade, Clock relogio) {
        this.validade = validade;
        this.relogio = relogio;
    }

    public ConversaAgendamento criar(String donoChave) {
        removerVencidas();
        Instant expiraEm = relogio.instant().plus(validade);
        while (true) {
            long id = Math.floorMod(aleatorio.nextLong(), LIMITE_ID) + 1;
            ConversaAgendamento conversa = new ConversaAgendamento(id, donoChave);
            if (conversas.putIfAbsent(id, new Entrada(conversa, expiraEm)) == null) {
                return conversa;
            }
        }
    }

    /** Devolve a conversa se existir e estiver dentro da validade; cada consulta renova a validade. */
    public Optional<ConversaAgendamento> buscar(Long id) {
        if (id == null) {
            return Optional.empty();
        }
        Instant agora = relogio.instant();
        Entrada entrada = conversas.get(id);
        if (entrada == null) {
            return Optional.empty();
        }
        if (!entrada.expiraEm().isAfter(agora)) {
            conversas.remove(id, entrada);
            return Optional.empty();
        }
        conversas.replace(id, entrada, new Entrada(entrada.conversa(), agora.plus(validade)));
        return Optional.of(entrada.conversa());
    }

    public void remover(Long id) {
        if (id != null) {
            conversas.remove(id);
        }
    }

    public int quantidade() {
        removerVencidas();
        return conversas.size();
    }

    private void removerVencidas() {
        Instant agora = relogio.instant();
        conversas.entrySet().removeIf(e -> !e.getValue().expiraEm().isAfter(agora));
    }
}
