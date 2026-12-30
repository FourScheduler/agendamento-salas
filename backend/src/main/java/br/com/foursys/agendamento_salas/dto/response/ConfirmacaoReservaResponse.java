package br.com.foursys.agendamento_salas.dto.response;

import br.com.foursys.agendamento_salas.enums.StatusAgendamento;

import java.time.LocalTime;
import java.util.List;

/**
 * Resposta da criação de uma reserva no calendário Microsoft. {@code status} é CONFIRMADO quando as salas
 * aceitaram o convite e AGUARDANDO_CONFIRMACAO quando ainda não responderam. Todas as salas de uma
 * reserva compartilham o mesmo {@code id} (um evento só).
 */
public record ConfirmacaoReservaResponse(
        String id,
        SalaResponse sala,
        LocalTime inicio,
        LocalTime fim,
        StatusAgendamento status,
        UsuarioResponse solicitante,
        List<ReservaCriada> agendamentos
) {
    public record ReservaCriada(String id, SalaResponse sala) {
    }
}
