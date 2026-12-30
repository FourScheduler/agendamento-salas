package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.domain.ConversaAgendamento;
import br.com.foursys.agendamento_salas.dto.request.CriarAgendamentoRequest;
import br.com.foursys.agendamento_salas.dto.request.SelecionarSalaRequest;
import br.com.foursys.agendamento_salas.dto.response.*;
import br.com.foursys.agendamento_salas.enums.StatusAgendamento;
import br.com.foursys.agendamento_salas.exception.ConversaNaoEncontradaException;
import br.com.foursys.agendamento_salas.exception.SalaInexistenteException;
import br.com.foursys.agendamento_salas.exception.UsuarioSemPermissaoException;
import br.com.foursys.agendamento_salas.exception.ValidacaoBuscaException;

import br.com.foursys.agendamento_salas.security.Solicitante;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Assistente de reservas. A conversa fica na memória (com validade) e pertence a quem a iniciou.
 *
 * <p>As sugestões vêm da disponibilidade do Exchange (Graph) e a confirmação cria o
 * evento no calendário, sem banco.

 */
@Service
public class OrquestradorAgendamentoService {

    private static final Logger log = LoggerFactory.getLogger(OrquestradorAgendamentoService.class);

    private final ConversasEmMemoria conversas;
    private final OllamaService ollamaService;
    private final SalaService salaService;

    private final ReservaMicrosoftService reservaMicrosoftService;
    private final CatalogoSalas catalogoSalas;

    public OrquestradorAgendamentoService(
            ConversasEmMemoria conversas,
            OllamaService ollamaService,
            SalaService salaService,

            ReservaMicrosoftService reservaMicrosoftService,
            CatalogoSalas catalogoSalas
    ) {
        this.conversas = conversas;
        this.ollamaService = ollamaService;
        this.salaService = salaService;

        this.reservaMicrosoftService = reservaMicrosoftService;
        this.catalogoSalas = catalogoSalas;
    }

    public IniciarConversaResponse iniciarConversa(Authentication autenticacao) {
        Solicitante solicitante = Solicitante.de(autenticacao);
        ConversaAgendamento conversa = conversas.criar(solicitante.chave());
        log.info("Conversa de agendamento iniciada. conversaId={}, estado={}", conversa.getId(), conversa.getStatus());

        return IniciarConversaResponse.builder()
                .conversaId(conversa.getId())
                .status(conversa.getStatus())
                .build();
    }

    public OrquestradorAgendamentoResponse processarMensagem(
            Long conversaId,
            String mensagem,
            Authentication autenticacao
    ) {
        log.info("Processando mensagem de agendamento. conversaId={}", conversaId);
        ConversaAgendamento conversa = buscarConversaDoUsuario(conversaId, autenticacao);

        conversa.setStatus(StatusAgendamento.INTERPRETANDO);

        InterpretarAgendamentoResponse interpretacao =
                ollamaService.interpretarAgendamento(
                        mensagem,
                        conversa.getDataAgendamento(),
                        conversa.getHoraInicio(),
                        conversa.getHoraFim(),
                        conversa.getQntdPessoas(),
                        conversa.getLocalizacao()
                );

        atualizarInformacoes(interpretacao, conversa);

        if (!validarInformacoes(conversa)) {
            String pergunta = montarPerguntaInformacaoFaltante(conversa);
            log.info(
                    "Conversa aguarda informacoes para buscar salas. conversaId={}, estado={}",
                    conversaId,
                    conversa.getStatus()
            );
            return montarResposta(conversa, pergunta, List.of());
        }

        List<SalaResponse> salasEncontradas = consultarDisponibilidade(conversa, autenticacao);

        if (salasEncontradas.isEmpty()) {
            conversa.setStatus(StatusAgendamento.ERRO);
            log.info("Nenhuma sala disponivel para a conversa. conversaId={}", conversaId);
            return montarResposta(conversa, "Não encontrei salas disponíveis para esse horário.", List.of());
        }

        List<SugestaoSalaResponse> sugestoes = montarSugestoes(salasEncontradas);

        conversa.setStatus(StatusAgendamento.AGUARDANDO_ESCOLHA);
        log.info("Disponibilidade consultada. conversaId={}, quantidadeSugestoes={}", conversaId, sugestoes.size());

        return montarResposta(conversa, "Encontrei algumas salas disponíveis. Qual você prefere?", sugestoes);
    }

    public OrquestradorAgendamentoResponse selecionarSala(
            Long conversaId,
            SelecionarSalaRequest request,
            Authentication autenticacao
    ) {
        log.info("Registrando sala escolhida na conversa. conversaId={}, salaId={}", conversaId, request.salaId());
        ConversaAgendamento conversa = buscarConversaDoUsuario(conversaId, autenticacao);

        String nomeDaSala = nomeDaSala(request.salaId(), autenticacao);

        conversa.setSalaEscolhidaId(request.salaId());
        conversa.setSalaEscolhidaNome(nomeDaSala);
        conversa.setStatus(StatusAgendamento.AGUARDANDO_CONFIRMACAO);
        log.info("Sala escolhida; aguardando confirmacao. conversaId={}, salaId={}", conversaId, request.salaId());

        return montarResposta(
                conversa,
                "Você escolheu a sala " + nomeDaSala + ". Deseja confirmar o agendamento?",
                List.of()
        );
    }

    public OrquestradorAgendamentoResponse confirmarAgendamento(
            Long conversaId,
            Authentication autenticacao
    ) {
        log.info("Iniciando confirmacao da conversa. conversaId={}", conversaId);
        ConversaAgendamento conversa = buscarConversaDoUsuario(conversaId, autenticacao);

        if (!validarInformacoes(conversa) || conversa.getSalaEscolhidaId() == null) {
            throw new ValidacaoBuscaException(
                    "Faltam dados para confirmar o agendamento. Informe data, horários, pessoas e escolha uma sala."
            );
        }

        conversa.setStatus(StatusAgendamento.RESERVANDO);

        CriarAgendamentoRequest pedido = new CriarAgendamentoRequest(
                List.of(new CriarAgendamentoRequest.SalaRef(conversa.getSalaEscolhidaId())),
                conversa.getDataAgendamento(),
                conversa.getHoraInicio(),
                conversa.getHoraFim(),
                conversa.getQntdPessoas(),
                null,
                conversa.getTitulo()
        );

        StatusAgendamento resultado;
        String reservaId;
        try {
            ConfirmacaoReservaResponse reserva = reservaMicrosoftService.criar(autenticacao, pedido);
            resultado = reserva.status();
            reservaId = reserva.id();

        } catch (RuntimeException falha) {
            // Sala ocupada, sem permissão etc.: a conversa continua para o usuário ajustar ou tentar de novo.
            conversa.setStatus(StatusAgendamento.AGUARDANDO_CONFIRMACAO);
            throw falha;
        }

        boolean aguardandoSala = resultado == StatusAgendamento.AGUARDANDO_CONFIRMACAO;
        conversa.setStatus(aguardandoSala ? StatusAgendamento.AGUARDANDO_CONFIRMACAO : StatusAgendamento.CONFIRMADO);
        log.info(
                "Reserva criada pela conversa. conversaId={}, reservaId={}, salaId={}, status={}",
                conversaId,
                reservaId,
                conversa.getSalaEscolhidaId(),
                resultado
        );
        // A reserva já existe: a conversa cumpriu o papel e não precisa continuar na memória.
        conversas.remover(conversaId);

        return montarResposta(
                conversa,
                aguardandoSala
                        ? "Reserva solicitada! Aguardando a confirmação da sala."
                        : "Agendamento realizado com sucesso!",
                List.of()
        );
    }

    /** Conversa existente, ainda válida e pertencente ao usuário autenticado (evita acesso a conversa alheia). */
    public ConversaAgendamento buscarConversaDoUsuario(Long conversaId, Authentication autenticacao) {
        Solicitante solicitante = Solicitante.de(autenticacao);
        ConversaAgendamento conversa = conversas.buscar(conversaId)
                .orElseThrow(ConversaNaoEncontradaException::new);

        if (!conversa.getDonoChave().equals(solicitante.chave())) {
            throw new UsuarioSemPermissaoException();
        }
        return conversa;
    }

    private String nomeDaSala(Long salaId, Authentication autenticacao) {
        return catalogoSalas.porId(salaId).orElseThrow(SalaInexistenteException::new).nome();
    }


    private void atualizarInformacoes(
            InterpretarAgendamentoResponse interpretacao,
            ConversaAgendamento conversa
    ) {
        if (interpretacao.data() != null && interpretacao.data().informado()) {
            conversa.setDataAgendamento(interpretacao.data().valor());
        }

        if (interpretacao.inicio() != null && interpretacao.inicio().informado()) {
            conversa.setHoraInicio(interpretacao.inicio().valor());
        }

        if (interpretacao.fim() != null && interpretacao.fim().informado()) {
            conversa.setHoraFim(interpretacao.fim().valor());
        }

        if (interpretacao.quantidadePessoas() != null && interpretacao.quantidadePessoas().informado()) {
            conversa.setQntdPessoas(interpretacao.quantidadePessoas().valor());
        }

        if (interpretacao.localizacao() != null && interpretacao.localizacao().informado()) {
            conversa.setLocalizacao(interpretacao.localizacao().valor());
        }

        boolean fimInformado = interpretacao.fim() != null && interpretacao.fim().informado();

        boolean duracaoInformada =
                interpretacao.duracaoMinutos() != null
                        && interpretacao.duracaoMinutos().informado()
                        && interpretacao.duracaoMinutos().valor() != null;

        // Duração ("por 1h") vira horário de término calculado em Java;
        // horário final explícito ("até 15h") tem prioridade.
        if (duracaoInformada && !fimInformado && conversa.getHoraInicio() != null) {
            conversa.setHoraFim(conversa.getHoraInicio().plusMinutes(interpretacao.duracaoMinutos().valor()));
        }
    }

    private boolean validarInformacoes(ConversaAgendamento conversa) {
        boolean informacoesCompletas =
                conversa.getDataAgendamento() != null
                        && conversa.getHoraInicio() != null
                        && conversa.getHoraFim() != null
                        && conversa.getQntdPessoas() != null;

        if (!informacoesCompletas) {
            conversa.setStatus(StatusAgendamento.AGUARDANDO_INFORMACAO);
            return false;
        }
        return true;
    }

    public List<SalaResponse> consultarDisponibilidade(ConversaAgendamento conversa, Authentication autenticacao) {
        conversa.setStatus(StatusAgendamento.CONSULTANDO_DISPONIBILIDADE);

        List<SalaResponse> salas = salaService.buscarSalasDisponiveisMicrosoft(
                autenticacao,
                conversa.getDataAgendamento(),
                conversa.getHoraInicio(),
                conversa.getHoraFim(),
                conversa.getQntdPessoas()
        );


        // Salas restritas não são sugestões do assistente.
        return salas.stream()
                .filter(sala -> !Boolean.TRUE.equals(sala.restrito()))
                .toList();
    }

    private List<SugestaoSalaResponse> montarSugestoes(List<SalaResponse> salas) {
        return salas.stream()
                .map(sala -> new SugestaoSalaResponse(
                        sala.id(),
                        sala.nome(),
                        sala.capacidade(),
                        sala.localizacao()
                ))
                .toList();
    }

    private OrquestradorAgendamentoResponse montarResposta(
            ConversaAgendamento conversa,
            String mensagem,
            List<SugestaoSalaResponse> sugestoes
    ) {
        return new OrquestradorAgendamentoResponse(
                conversa.getId(),
                conversa.getStatus(),
                mensagem,
                sugestoes,
                conversa.getDataAgendamento(),
                conversa.getHoraInicio(),
                conversa.getHoraFim(),
                conversa.getQntdPessoas()
        );
    }

    private String montarPerguntaInformacaoFaltante(ConversaAgendamento conversa) {
        if (conversa.getDataAgendamento() == null) {
            return "Qual data você deseja realizar o agendamento?";
        }

        if (conversa.getHoraInicio() == null) {
            return "A partir de qual horário você deseja reservar a sala?";
        }

        if (conversa.getHoraFim() == null) {
            return "Até qual horário você deseja reservar a sala?";
        }

        if (conversa.getQntdPessoas() == null) {
            return "Quantas pessoas utilizarão a sala?";
        }

        return null;
    }
}
