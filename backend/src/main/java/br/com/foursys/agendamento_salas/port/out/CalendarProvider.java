package br.com.foursys.agendamento_salas.port.out;

import org.springframework.security.core.Authentication;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Porta de saída para o calendário corporativo (Exchange Online, via Microsoft Graph).
 * Contrato em {@code docs/contratos-api.md}, seção "Integração de calendário".
 *
 * <p>Todas as operações usam a identidade do usuário logado: o que for lido ou criado acontece
 * na agenda dele. Horários no fuso de Brasília.
 */
public interface CalendarProvider {

    /** Perfil básico do diretório, sem dados além dos necessários para convidar. */
    record UsuarioDiretorio(String id, String nome, String email) {}

    /** Busca usuários da organização com o token delegado do usuário autenticado. */
    List<UsuarioDiretorio> buscarUsuarios(Authentication usuario, String termo);

    /** Resultado de uma sala (caixa) numa janela de tempo. */

    enum Situacao {
        LIVRE,
        OCUPADA,
        /** Não foi possível saber (erro ao consultar a caixa). Nunca deve ser tratada como livre. */
        INDETERMINADA
    }

    /** Compromisso de uma caixa dentro da janela consultada, com os horários exatos. */
    record Compromisso(LocalDateTime inicio, LocalDateTime fim, String status) {

        /** O Graph também devolve free e workingElsewhere, que não bloqueiam a sala. */
        public boolean bloqueiaASala() {
            return "busy".equals(status) || "tentative".equals(status) || "oof".equals(status);
        }
    }


    /**
     * Agenda de uma caixa na janela consultada.
     *
     * @param disponibilidade texto {@code availabilityView} do Graph (um dígito por intervalo), ou nulo
     * @param erro            motivo informado pelo Graph quando a situação é indeterminada, ou nulo
     */
    record AgendaCaixa(
            String caixa,
            Situacao situacao,
            String disponibilidade,
            List<Compromisso> compromissos,
            String erro
    ) {
    }

    /**
     * Consulta a disponibilidade de várias caixas. Devolve uma entrada por caixa pedida, na mesma ordem;
     * caixa que o Graph não respondeu volta como {@link Situacao#INDETERMINADA}.
     */
    List<AgendaCaixa> consultarDisponibilidade(
            Authentication usuario, List<String> caixas, LocalDateTime inicio, LocalDateTime fim, int intervaloMinutos);

    /**
     * Cria o evento na agenda do usuário (organizador), convidando a sala como recurso. O mesmo
     * {@code transactionId} numa repetição não duplica o evento.
     */
    default Map<String, Object> criarEvento(
            Authentication usuario, String caixaSala, String assunto,
            LocalDateTime inicio, LocalDateTime fim, String transactionId) {
        return criarEvento(usuario, List.of(caixaSala), List.of(), assunto, inicio, fim, transactionId);
    }

    /**
     * Cria um único evento na agenda do usuário (organizador) convidando todas as caixas como recurso e,
     * opcionalmente, outras pessoas como participantes obrigatórios. O mesmo {@code transactionId}
     * numa repetição não duplica o evento.
     */
    Map<String, Object> criarEvento(
            Authentication usuario, List<String> caixasSala, List<String> convidados, String assunto,
            LocalDateTime inicio, LocalDateTime fim, String transactionId);

    /** Lê o evento de volta, incluindo a resposta de cada convidado (a sala aceitou ou recusou?). */
    Map<String, Object> consultarEvento(Authentication usuario, String eventoId);

    /** Apaga o evento da agenda do organizador; a sala recebe o cancelamento. */
    void cancelarEvento(Authentication usuario, String eventoId);

    /** Convidado de um evento. {@code resposta}: accepted, declined, tentativelyAccepted, none... */
    record Convidado(String email, String tipo, String resposta) {

        public boolean recurso() {
            return "resource".equalsIgnoreCase(tipo);
        }
    }

    /** Evento da agenda do usuário, com os horários no fuso de Brasília. */
    record Evento(
            String id,
            String assunto,
            LocalDateTime inicio,
            LocalDateTime fim,
            boolean cancelado,
            LocalDateTime criadoEm,
            List<Convidado> convidados,
            String transactionId

    ) {

        /** Lê o JSON do Graph ({@code id, subject, start, end, isCancelled, createdDateTime, attendees}). */
        public static Evento de(Map<?, ?> json) {
            List<Convidado> convidados = new java.util.ArrayList<>();
            if (json.get("attendees") instanceof List<?> lista) {
                for (Object item : lista) {
                    if (!(item instanceof Map<?, ?> convidado)) {
                        continue;
                    }
                    String email = convidado.get("emailAddress") instanceof Map<?, ?> e
                            && e.get("address") instanceof String a ? a : null;
                    String resposta = convidado.get("status") instanceof Map<?, ?> s
                            && s.get("response") instanceof String r ? r : "none";
                    Object tipo = convidado.get("type");
                    if (email != null) {
                        convidados.add(new Convidado(email, tipo == null ? "required" : tipo.toString(), resposta));
                    }
                }
            }
            Object assunto = json.get("subject");
            return new Evento(
                    json.get("id") instanceof String id ? id : null,
                    assunto == null ? null : assunto.toString(),
                    horario(json.get("start")),
                    horario(json.get("end")),
                    Boolean.TRUE.equals(json.get("isCancelled")),
                    json.get("createdDateTime") instanceof String c ? instante(c) : null,
                    convidados,
                    json.get("transactionId") instanceof String id ? id : null);

        }

        private static LocalDateTime horario(Object dateTimeTimeZone) {
            if (dateTimeTimeZone instanceof Map<?, ?> mapa && mapa.get("dateTime") instanceof String texto) {
                return LocalDateTime.parse(texto);
            }
            return null;
        }

        /** {@code createdDateTime} vem em UTC com sufixo Z; convertido para Brasília (UTC-3). */
        private static LocalDateTime instante(String texto) {
            try {
                return java.time.OffsetDateTime.parse(texto)
                        .atZoneSameInstant(java.time.ZoneId.of("America/Sao_Paulo")).toLocalDateTime();
            } catch (java.time.format.DateTimeParseException ex) {
                return null;
            }
        }
    }

    /**
     * Eventos da agenda do usuário que cruzam a janela (calendarView), já expandidas as repetições.
     * Percorre as páginas do Graph.
     */
    List<Evento> listarEventos(Authentication usuario, LocalDateTime inicio, LocalDateTime fim);
}

