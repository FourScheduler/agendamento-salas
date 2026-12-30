package br.com.foursys.agendamento_salas.dto.response;

import br.com.foursys.agendamento_salas.enums.StatusAgendamento;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * Reserva lida do calendário Microsoft. Mesmo formato de {@link AgendamentoResponse}, mas o {@code id}
 * é o texto opaco do evento no Exchange. Uma reserva de várias salas é um único evento: aparece uma vez
 * por sala, todas com o mesmo {@code id}.
 *
 * <p>{@code qntdPessoas} fica nulo: o Exchange não guarda a quantidade de pessoas.
 */
public record ReservaResponse(
        String id,
        SalaResponse salaId,
        LocalDate dataAgendamento,
        LocalDateTime dataCriacao,
        LocalTime horaInicio,
        LocalTime horaFim,
        Integer qntdPessoas,
        String titulo,
        UsuarioResponse usuarioIdSolicitante,
        StatusAgendamento status
) {
}
