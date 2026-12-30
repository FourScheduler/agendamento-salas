package br.com.foursys.agendamento_salas.domain;

import br.com.foursys.agendamento_salas.enums.StatusAgendamento;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Conversa do assistente de reservas. Vive só na memória do backend, com validade
 * (ver {@code ConversasEmMemoria}); nada disso vai para banco.
 *
 * <p>O dono é identificado por {@code tid:oid} no login Microsoft (ou {@code local:<id>} no legado),
 * e só ele consegue continuar a conversa.
 */
@Getter
@Setter
public class ConversaAgendamento {

    private final Long id;
    private final String donoChave;

    private StatusAgendamento status;
    private LocalDate dataAgendamento;
    private LocalTime horaInicio;
    private LocalTime horaFim;
    private Integer qntdPessoas;
    private String localizacao;
    private String titulo;
    private Long salaEscolhidaId;
    private String salaEscolhidaNome;

    public ConversaAgendamento(Long id, String donoChave) {
        this.id = id;
        this.donoChave = donoChave;
        this.status = StatusAgendamento.RECEBENDO_SOLICITACAO;
    }
}
