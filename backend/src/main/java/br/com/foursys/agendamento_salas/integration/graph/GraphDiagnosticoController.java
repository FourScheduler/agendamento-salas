package br.com.foursys.agendamento_salas.integration.graph;

import br.com.foursys.agendamento_salas.port.out.CalendarProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;


/**
 * Endpoint temporário para provar a integração com o Graph (permissão, consentimento e renovação do token).
 * Só existe com {@code app.graph.diagnostico-enabled=true} e exige usuário autenticado, ADMIN ou USER (ver SecurityConfig).

 * Remover quando a busca de salas passar a usar o Graph de verdade.
 */
@RestController
@RequestMapping("/api/graph/diagnostico")
@ConditionalOnProperty(name = "app.graph.diagnostico-enabled", havingValue = "true")
public class GraphDiagnosticoController {

    private static final int MAX_CAIXAS = 20;
    private static final long MAX_MINUTOS_TESTE = 120;


    private final CalendarProvider graph;

    public GraphDiagnosticoController(CalendarProvider graph) {
        this.graph = graph;
    }


    @GetMapping("/disponibilidade")
    public ResponseEntity<?> disponibilidade(
            Authentication usuario,
            @RequestParam List<String> salas,
            @RequestParam LocalDate data,
            @RequestParam LocalTime horaInicio,
            @RequestParam LocalTime horaFim
    ) {
        if (salas.isEmpty() || salas.size() > MAX_CAIXAS || !horaFim.isAfter(horaInicio)) {
            return erro(HttpStatus.BAD_REQUEST,
                    "Informe de 1 a " + MAX_CAIXAS + " e-mails de sala e um horário final posterior ao inicial.");
        }

        try {
            return ResponseEntity.ok(graph.consultarDisponibilidade(
                    usuario, salas, data.atTime(horaInicio), data.atTime(horaFim), 30));
        } catch (GraphSemAcessoException ex) {
            return erro(HttpStatus.CONFLICT, ex.getMessage());
        } catch (RestClientResponseException ex) {
            // Devolve o erro do Graph como está: 401/403 indicam permissão ou consentimento; 404, caixa inexistente.
            return erro(HttpStatus.valueOf(ex.getStatusCode().value()),
                    "Graph respondeu " + ex.getStatusCode().value() + ": " + ex.getResponseBodyAsString());
        }
    }

    /**
     * Cria um evento de teste na agenda de quem chama, convidando a sala. A duração é limitada a 30–120
     * minutos e o assunto padrão deixa claro que pode ser apagado. Repetir a chamada com o mesmo
     * {@code transacao} não duplica o evento.

     */
    @PostMapping("/reserva")
    public ResponseEntity<?> criarReserva(
            Authentication usuario,
            @RequestParam String sala,
            @RequestParam LocalDate data,
            @RequestParam LocalTime horaInicio,
            @RequestParam LocalTime horaFim,
            @RequestParam(defaultValue = "TESTE Agendamento de Salas - pode apagar") String assunto,
            @RequestParam(required = false) String transacao
    ) {
        long minutos = Duration.between(horaInicio, horaFim).toMinutes();
        if (sala.isBlank() || minutos < 30 || minutos > MAX_MINUTOS_TESTE) {
            return erro(HttpStatus.BAD_REQUEST,
                    "Informe uma sala e uma duração de 30 a " + MAX_MINUTOS_TESTE + " minutos (hora final depois da inicial).");
        }
        String transactionId = (transacao == null || transacao.isBlank()) ? UUID.randomUUID().toString() : transacao;

        return executar(() -> {
            Map<String, Object> evento = graph.criarEvento(
                    usuario, sala.trim(), assunto, data.atTime(horaInicio), data.atTime(horaFim), transactionId);
            Map<String, Object> corpo = new LinkedHashMap<>();
            corpo.put("id", evento.get("id"));
            corpo.put("transacao", transactionId);
            corpo.put("proximoPasso", "Aguarde alguns segundos e consulte GET /api/graph/diagnostico/reserva/{id}");
            corpo.put("evento", evento);
            return ResponseEntity.status(HttpStatus.CREATED).body(corpo);
        });
    }

    /** Mostra o evento e a resposta de cada convidado: {@code attendees[].status.response}. */
    @GetMapping("/reserva/{id}")
    public ResponseEntity<?> consultarReserva(Authentication usuario, @PathVariable String id) {
        return executar(() -> ResponseEntity.ok(graph.consultarEvento(usuario, limparId(id))));

    }

    /** Apaga o evento de teste; a sala recebe o cancelamento. */
    @DeleteMapping("/reserva/{id}")
    public ResponseEntity<?> cancelarReserva(Authentication usuario, @PathVariable String id) {
        return executar(() -> {
            graph.cancelarEvento(usuario, limparId(id));

            return ResponseEntity.noContent().build();
        });
    }

    /** Tira aspas, chaves e espaços que costumam vir junto ao copiar o id da resposta JSON. */
    private static String limparId(String id) {
        return id.replaceAll("[\"'{}\\s]", "");
    }

    private ResponseEntity<?> executar(Supplier<ResponseEntity<?>> acao) {

        try {
            return acao.get();
        } catch (GraphSemAcessoException ex) {
            return erro(HttpStatus.CONFLICT, ex.getMessage());
        } catch (RestClientResponseException ex) {
            return erro(HttpStatus.valueOf(ex.getStatusCode().value()),
                    "Graph respondeu " + ex.getStatusCode().value() + ": " + ex.getResponseBodyAsString());
        }
    }

    private static ResponseEntity<Map<String, Object>> erro(HttpStatus status, String mensagem) {

        return ResponseEntity.status(status).body(Map.of("status", status.value(), "message", mensagem));
    }
}
