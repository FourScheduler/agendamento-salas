package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.domain.ConversaAgendamento;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConversasEmMemoriaTest {

    private static final long MAIOR_INTEIRO_SEGURO_NO_NAVEGADOR = (1L << 53) - 1;

    private Relogio relogio;
    private ConversasEmMemoria conversas;

    @BeforeEach
    void setUp() {
        relogio = new Relogio();
        conversas = new ConversasEmMemoria(Duration.ofMinutes(30), relogio);
    }

    @Test
    void criaEBuscaAConversaDoDono() {
        ConversaAgendamento criada = conversas.criar("tenant:oid");

        assertEquals("tenant:oid", criada.getDonoChave());
        assertSame(criada, conversas.buscar(criada.getId()).orElseThrow());
    }

    @Test
    void idsSaoDiferentesEcabemNoNavegador() {
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            Long id = conversas.criar("dono").getId();
            assertTrue(id > 0 && id <= MAIOR_INTEIRO_SEGURO_NO_NAVEGADOR);
            ids.add(id);
        }
        assertEquals(200, ids.size());
    }

    @Test
    void conversaVenceDepoisDoPrazoSemUso() {
        Long id = conversas.criar("dono").getId();

        relogio.avancar(Duration.ofMinutes(30));

        assertTrue(conversas.buscar(id).isEmpty());
        assertEquals(0, conversas.quantidade());
    }

    @Test
    void cadaUsoRenovaAValidade() {
        Long id = conversas.criar("dono").getId();

        relogio.avancar(Duration.ofMinutes(20));
        assertTrue(conversas.buscar(id).isPresent());
        relogio.avancar(Duration.ofMinutes(20));

        assertTrue(conversas.buscar(id).isPresent());
    }

    @Test
    void removerApagaAConversa() {
        Long id = conversas.criar("dono").getId();

        conversas.remover(id);

        assertFalse(conversas.buscar(id).isPresent());
    }

    @Test
    void idNuloOuDesconhecidoNaoEncontra() {
        assertTrue(conversas.buscar(null).isEmpty());
        assertTrue(conversas.buscar(123L).isEmpty());
        conversas.remover(null);
    }

    @Test
    void criarLimpaAsVencidas() {
        conversas.criar("a");
        relogio.avancar(Duration.ofMinutes(31));

        conversas.criar("b");

        assertEquals(1, conversas.quantidade());
    }

    private static final class Relogio extends Clock {
        private Instant agora = Instant.parse("2026-10-09T12:00:00Z");

        void avancar(Duration tempo) {
            agora = agora.plus(tempo);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return agora;
        }
    }
}
