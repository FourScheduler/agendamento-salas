package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.port.out.CalendarProvider.AgendaCaixa;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider.Situacao;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class CacheAgendasTests {

    private static final LocalDateTime INICIO = LocalDateTime.of(2030, 1, 7, 14, 0);
    private static final LocalDateTime FIM = INICIO.plusHours(1);

    /** Relógio que só anda quando o teste manda. */
    private static final class RelogioManual extends Clock {
        private Instant agora = Instant.parse("2030-01-01T12:00:00Z");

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

    private static Map<String, AgendaCaixa> resposta(Situacao situacao) {
        return Map.of("sala@foursys.com.br", new AgendaCaixa("sala@foursys.com.br", situacao, null, List.of(), null));
    }

    @Test
    void reaproveitaAConsultaAteVencerEDepoisConsultaDeNovo() {
        RelogioManual relogio = new RelogioManual();
        CacheAgendas cache = new CacheAgendas(Duration.ofSeconds(30), relogio);
        AtomicInteger consultas = new AtomicInteger();

        cache.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });
        relogio.avancar(Duration.ofSeconds(29));
        cache.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });
        assertThat(consultas).hasValue(1);

        relogio.avancar(Duration.ofSeconds(2));
        cache.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });
        assertThat(consultas).hasValue(2);
    }

    @Test
    void janelasDiferentesNaoSeMisturam() {
        CacheAgendas cache = new CacheAgendas(Duration.ofSeconds(30), new RelogioManual());
        AtomicInteger consultas = new AtomicInteger();

        cache.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });
        cache.obter(INICIO, FIM.plusHours(1), () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });

        assertThat(consultas).hasValue(2);
    }

    @Test
    void naoGuardaRespostaComSalaIndeterminada() {
        CacheAgendas cache = new CacheAgendas(Duration.ofSeconds(30), new RelogioManual());
        AtomicInteger consultas = new AtomicInteger();

        cache.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.INDETERMINADA); });
        cache.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });
        cache.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });

        assertThat(consultas).hasValue(2);
    }

    @Test
    void validadeZeraDesligaOCacheELimparDescartaOQueHavia() {
        AtomicInteger consultas = new AtomicInteger();
        CacheAgendas desligado = new CacheAgendas(0);
        desligado.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });
        desligado.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });
        assertThat(consultas).hasValue(2);

        CacheAgendas cache = new CacheAgendas(Duration.ofSeconds(30), new RelogioManual());
        cache.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });
        cache.limpar();
        cache.obter(INICIO, FIM, () -> { consultas.incrementAndGet(); return resposta(Situacao.LIVRE); });
        assertThat(consultas).hasValue(4);
    }
}
