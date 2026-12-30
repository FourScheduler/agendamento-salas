import { DestroyRef, Component, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { firstValueFrom } from 'rxjs';
import { BuscaSalasRequest, OcupacaoSala, OrquestradorResposta, SugestaoSala, ParticipanteDiretorio } from '../../core/models/api.models';
import { ParticipantesService } from '../../core/services/participantes.service';

import { erroDeAutenticacao, mensagemDeErro } from '../../core/http/api-error';
import { AuthService } from '../../core/services/auth.service';
import { SalasService } from '../../core/services/salas.service';
import { ReservasService } from '../../core/services/reservas.service';
import { ConversasService } from '../../core/services/conversas.service';
import { SalaPlanta, resolverEstados } from '../../core/data/mapa-mock';
import {
  fimDeJornada,
  ehFimDeSemana,
  hojeIso,
  normalizarNome,
  paraHora,
  paraMinutos,
  proximoDiaUtilIso,
  proximaHoraCheia,
} from '../../core/util/formatos';
import { MapaSalas } from './mapa-salas';
import { PainelReserva } from './painel-reserva';
import { AssistenteIa, RespostaAssistente } from '../../shared/assistente-ia/assistente-ia';
import { MENSAGEM_TOKEN_INVALIDO, ToastService } from '../../shared/toast/toast';
import { AvisoRegrasSalas } from '../../shared/aviso-regras-salas/aviso-regras-salas';

@Component({
  selector: 'app-agendamento',
  imports: [MapaSalas, PainelReserva, AssistenteIa, AvisoRegrasSalas],
  templateUrl: './agendamento.html',
  styleUrl: './agendamento.css',
})
export class Agendamento implements OnInit {
  private readonly salasService = inject(SalasService);
  private readonly reservasService = inject(ReservasService);
  private readonly participantesService = inject(ParticipantesService);

  private readonly conversasService = inject(ConversasService);
  protected readonly auth = inject(AuthService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly toast = inject(ToastService);

  /** Conversa aberta com o assistente; nula quando não há em andamento. */
  private conversaId: number | null = null;
  private readonly dataAssistenteInvalida = signal(false);

  readonly duracoes = [15, 30, 45, 60, 75, 90, 105, 120];
  readonly hoje = hojeIso();

  readonly data = signal(
    ehFimDeSemana(this.hoje) ? proximoDiaUtilIso(this.hoje) : this.hoje,
  );
  readonly horaInicio = signal(ehFimDeSemana(this.hoje) ? '08:00' : proximaHoraCheia());
  readonly duracao = signal(60);
  readonly pessoas = signal(1);
  readonly equipamentos = signal(false);
  readonly tituloReuniao = signal('');
  readonly participantes = signal<ParticipanteDiretorio[]>([]);
  readonly sugestoesParticipantes = signal<ParticipanteDiretorio[]>([]);
  readonly buscandoParticipantes = signal(false);
  readonly erroParticipantes = signal<string | null>(null);
  private buscaParticipantesTimer: ReturnType<typeof setTimeout> | null = null;
  private sequenciaBusca = 0;

  constructor() {
    this.destroyRef.onDestroy(() => {
      if (this.buscaParticipantesTimer) clearTimeout(this.buscaParticipantesTimer);
      this.sequenciaBusca++;
    });
  }

  pesquisarParticipantes(termo: string): void {

    if (this.buscaParticipantesTimer) clearTimeout(this.buscaParticipantesTimer);
    this.buscaParticipantesTimer = null;
    const sequencia = ++this.sequenciaBusca;

    this.sugestoesParticipantes.set([]);
    this.erroParticipantes.set(null);
    if (termo.trim().length < 2) {
      this.buscandoParticipantes.set(false);
      return;
    }
    this.buscandoParticipantes.set(true);
    this.buscaParticipantesTimer = setTimeout(async () => {
      this.buscaParticipantesTimer = null;
      try {

        const usuarios = await firstValueFrom(this.participantesService.buscar(termo.trim()));
        if (sequencia === this.sequenciaBusca) {
          this.sugestoesParticipantes.set(usuarios.filter(usuario =>
            !this.participantes().some(p => p.email.toLowerCase() === usuario.email.toLowerCase())));
        }
      } catch (erro) {
        if (sequencia === this.sequenciaBusca) this.erroParticipantes.set(mensagemDeErro(erro));
      } finally {
        if (sequencia === this.sequenciaBusca) this.buscandoParticipantes.set(false);
      }
    }, 300);
  }

  adicionarParticipante(usuario: ParticipanteDiretorio): void {
    if (!this.participantes().some(p => p.email.toLowerCase() === usuario.email.toLowerCase())) {
      this.participantes.update(lista => [...lista, usuario]);
    }
    this.pesquisarParticipantes('');
  }

  removerParticipante(email: string): void {
    this.participantes.update(lista => lista.filter(p => p.email !== email));
  }


  readonly salas = signal<SalaPlanta[]>([]);
  /**
   * Ocupações do dia por requisição; `itens` nulo significa que a resposta ainda
   * não chegou (ou falhou) e a planta não pode arriscar um horário livre.
   */
  private readonly ocupacoesSalvas = signal<{
    data: string;
    itens: OcupacaoSala[] | null;
  } | null>(null);
  readonly selecionada = signal<string | null>(null);
  readonly carregando = signal(false);
  readonly erroApi = signal<string | null>(null);
  readonly erroValidacao = signal<string | null>(null);
  readonly autenticado = this.auth.autenticado;
  readonly usuario = this.auth.usuario;
  readonly confirmando = signal(false);
  readonly erroConfirmacao = signal<string | null>(null);

  readonly salaEscolhida = computed(() => {
    const nome = this.selecionada();
    if (!nome) {
      return null;
    }

    return this.salas().find((sala) => sala.nome === nome) ?? null;
  });

  /** Ocupações do dia exibido; nulas enquanto não carregadas. */
  readonly ocupacoes = computed(() => {
    const salvas = this.ocupacoesSalvas();
    return salvas && salvas.data === this.data() ? salvas.itens : null;
  });

  ngOnInit(): void {
    this.buscar();
  }

  alternarSalaNoMapa(nome: string): void {
    if (this.selecionada() === nome) {
      this.removerSala(nome);
    } else {
      this.selecionar(nome);
    }
  }

  selecionar(nome: string): void {
    const sala = this.salas().find((item) => item.nome === nome);
    this.selecionada.set(nome);
    this.limparErroConfirmacao();

    // Sala sem capacidade não limita as pessoas.

    if (sala && sala.capacidade !== null && this.pessoas() > sala.capacidade) {
      this.pessoas.set(sala.capacidade);
      this.buscar();
    }
  }

  atualizarData(valor: string): void {
    if (ehFimDeSemana(valor)) {
      this.erroValidacao.set('Agendamentos são permitidos apenas de segunda a sexta.');
      return;
    }

    this.dataAssistenteInvalida.set(false);
    this.data.set(valor);
    this.limparErroConfirmacao();
    this.buscar();
  }

  removerSala(nome: string): void {
    if (this.confirmando() || this.selecionada() !== nome) return;
    this.selecionada.set(null);
    this.limparErroConfirmacao();
    this.conversaId = null;
  }

  atualizarHora(valor: string): void {
    this.horaInicio.set(valor);
    this.limparErroConfirmacao();
    this.buscar();
  }

  atualizarDuracao(valor: number): void {
    this.duracao.set(valor);
    this.limparErroConfirmacao();
    this.buscar();
  }

  atualizarPessoas(valor: number): void {
    this.pessoas.set(valor);
    this.limparErroConfirmacao();
    this.buscar();
  }

  /**
   * Envia o pedido ao orquestrador do backend (interpretação com IA + busca de salas).
   * Propriedade arrow porque o assistente chama a função sem receptor e, nesse caso,
   * um método comum perde o `this`.
   */
  readonly processarMensagemAssistente = async (
    texto: string,
  ): Promise<RespostaAssistente> => {
    if (!this.auth.autenticado()) {
      return { texto: 'Faça login para usar o assistente de reservas.' };
    }

    try {
      await this.garantirConversa();
      const resposta = await firstValueFrom(
        this.conversasService.enviarMensagem(this.conversaId!, texto),
      );
      if (resposta.conversaId !== this.conversaId) return { texto: 'Escolha uma sala novamente.' };
      if (!this.sincronizarPainel(resposta)) {
        return { texto: this.mensagemDataAssistenteInvalida(resposta.mensagem) };
      }
      return this.montarRespostaAssistente(resposta);
    } catch (erro: unknown) {
      return { texto: mensagemDeErro(erro) };
    }
  };

  private async garantirConversa(): Promise<void> {
    if (this.conversaId !== null) {
      return;
    }
    const conversa = await firstValueFrom(this.conversasService.iniciar());
    this.conversaId = conversa.conversaId;
  }

  /** Converte a resposta do orquestrador em texto + ações do painel do assistente. */
  private montarRespostaAssistente(resposta: OrquestradorResposta): RespostaAssistente {
    if (resposta.estado === 'AGUARDANDO_ESCOLHA' && resposta.sugestoes.length > 0) {
      return {
        texto: resposta.mensagem,
        acoes: resposta.sugestoes.map((sugestao) => ({
          rotulo: `${sugestao.nome} · ${sugestao.capacidade} pessoas`,
          sugestao: true,
          aoClicar: () => this.selecionarSalaNoChat(resposta.conversaId, sugestao),
        })),
      };
    }

    if (resposta.estado === 'AGUARDANDO_CONFIRMACAO') {
      return {
        texto: resposta.mensagem,
        acoes: [
          {
            rotulo: 'Confirmar agendamento',
            primaria: true,
            aoClicar: () => this.confirmarNoChat(resposta.conversaId),
          },
          { rotulo: 'Ajustar', voltarEdicao: true },
        ],
      };
    }

    return { texto: resposta.mensagem };
  }

  /** Escolhe a sala no chat e reflete a escolha no mapa e no painel. */
  private async selecionarSalaNoChat(conversaId: number, sugestao: SugestaoSala): Promise<RespostaAssistente> {
    if (conversaId !== this.conversaId) return { texto: 'Escolha uma sala novamente.' };
    try {
      const resposta = await firstValueFrom(
        this.conversasService.selecionarSala(conversaId, sugestao.salaId),
      );
      if (conversaId !== this.conversaId) return { texto: 'Escolha uma sala novamente.' };
      this.selecionar(sugestao.nome);
      if (!this.sincronizarPainel(resposta)) {
        return { texto: this.mensagemDataAssistenteInvalida(resposta.mensagem) };
      }
      return this.montarRespostaAssistente(resposta);
    } catch (erro: unknown) {
      return { texto: mensagemDeErro(erro) };
    }
  }

  /** Confirma a reserva pela conversa e recarrega o mapa. */
  private async confirmarNoChat(conversaId: number): Promise<RespostaAssistente> {
    if (conversaId !== this.conversaId) return { texto: 'Escolha uma sala novamente.' };
    if (!this.auth.autenticado()) {
      this.toast.erro(MENSAGEM_TOKEN_INVALIDO);
      return { texto: MENSAGEM_TOKEN_INVALIDO };
    }
    if (this.confirmando()) return { texto: 'Aguarde, estou confirmando a reserva.' };
    if (this.dataAssistenteInvalida()) {
      return {
        texto: 'Agendamentos são permitidos apenas de segunda a sexta. Informe uma data útil.',
      };
    }

    this.confirmando.set(true);
    try {
      const resposta = await firstValueFrom(
        this.conversasService.confirmar(conversaId),
      );
      // A reserva foi criada; a próxima solicitação começa uma conversa nova.
      this.conversaId = null;
      this.limparErroConfirmacao();
      const horaInicio = resposta.horaInicio?.slice(0, 5) ?? this.horaInicio();
      const horaFim = resposta.horaFim?.slice(0, 5) ?? horaFinal(horaInicio, this.duracao());
      this.toast.sucesso(
        mensagemToastReserva(resposta.data ?? this.data(), horaInicio, horaFim),
      );
      this.reiniciarPainel();
      this.buscar();
      return { texto: resposta.mensagem };
    } catch (erro: unknown) {
      if (erroDeAutenticacao(erro)) this.toast.erro(MENSAGEM_TOKEN_INVALIDO);
      return { texto: mensagemDeErro(erro) };
    } finally {
      this.confirmando.set(false);
    }
  }

  /** Aplica no painel/mapa o que a IA interpretou (data, horário, pessoas). */
  private sincronizarPainel(resposta: OrquestradorResposta): boolean {
    if (resposta.data && ehFimDeSemana(resposta.data)) {
      this.dataAssistenteInvalida.set(true);
      this.erroValidacao.set('Agendamentos são permitidos apenas de segunda a sexta.');
      return false;
    }

    this.dataAssistenteInvalida.set(false);
    let mudou = false;

    if (resposta.data && resposta.data !== this.data()) {
      this.data.set(resposta.data);
      mudou = true;
    }

    if (resposta.horaInicio) {
      const hora = resposta.horaInicio.slice(0, 5);
      if (hora !== this.horaInicio()) {
        this.horaInicio.set(hora);
        mudou = true;
      }

      if (resposta.horaFim) {
        const inicio = paraMinutos(hora) ?? 0;
        const fim = paraMinutos(resposta.horaFim.slice(0, 5)) ?? 0;
        const duracao = fim - inicio;
        if (duracao > 0 && duracao !== this.duracao()) {
          this.duracao.set(duracao);
        }
      }
    }

    if (resposta.qntdPessoas && resposta.qntdPessoas !== this.pessoas()) {
      this.pessoas.set(resposta.qntdPessoas);
      mudou = true;
    }

    if (mudou) {
      this.limparErroConfirmacao();
      this.buscar();
    }

    return true;
  }

  async confirmarPainel(): Promise<void> {
    await this.confirmarReserva();
  }

  /** Fluxo único de confirmação: painel de resumo e ação Reservar do chat. */
  async confirmarReserva(): Promise<string> {
    if (!this.auth.autenticado()) {


      this.toast.erro(MENSAGEM_TOKEN_INVALIDO);
      return 'Faça login para reservar a sala.';
    }

    const sala = this.salaEscolhida();
    if (!sala) {
      return 'Escolha uma sala no mapa para reservar.';
    }

    if (this.confirmando()) {
      return 'Aguarde, estou confirmando a reserva.';
    }

    const falha = this.validar();
    if (falha) {
      this.erroValidacao.set(falha);
      return falha;
    }

    const horaFim = horaFinal(this.horaInicio(), this.duracao());
    this.confirmando.set(true);
    this.limparErroConfirmacao();

    try {
      const reserva = await firstValueFrom(
        this.reservasService.confirmar({
          salaId: [{ id: sala.id }],
          data: this.data(),
          horaInicio: this.horaInicio(),
          horaFim,
          qntdPessoas: this.pessoas(),
          titulo: this.tituloReuniao().trim(),
          participantes: this.participantes().map(p => p.email),

        }),
      );

      // A sala já foi validada antes da chamada. Ela também é usada como fallback para
      // respostas de versões anteriores da API que não retornem o objeto `sala`.
      const nomeSala = reserva.sala?.nome ?? sala.nome;
      // No calendário Microsoft o id é um texto longo do Exchange: não vale mostrá-lo.
      const aguardando = reserva.status === 'AGUARDANDO_CONFIRMACAO';
      const detalhes = this.auth.microsoft()
        ? ''
        : reserva.id != null
          ? ` (nº ${reserva.id}${reserva.status ? ` · ${reserva.status}` : ''})`
          : '';
      const texto = aguardando
        ? `Reserva solicitada para ${nomeSala} em ${this.data()}, das ${this.horaInicio()} às ${horaFim}. Aguardando a confirmação da sala.`
        : `Reserva confirmada para ${nomeSala} em ${this.data()}, das ${this.horaInicio()} às ${horaFim}${detalhes}.`;
      if (aguardando) {
        this.toast.sucesso(
          'Reserva solicitada',
          `${nomeSala} aguarda a confirmação da sala. Acompanhe em Minhas reservas.`,
        );
      } else {
        this.toast.sucesso(mensagemToastReserva(this.data(), this.horaInicio(), horaFim));
      }

      this.reiniciarPainel();
      this.buscar();
      return texto;
    } catch (erro: unknown) {
      const falha = mensagemDeErro(erro);
      if (erroDeAutenticacao(erro)) {
        this.toast.erro(MENSAGEM_TOKEN_INVALIDO);
      } else {
        this.toast.erro(falha);
      }
      this.erroConfirmacao.set(falha);

      return `Não consegui confirmar a reserva: ${falha}`;
    } finally {
      this.confirmando.set(false);
    }
  }

  buscar(): void {
    const falha = this.validar();
    if (falha) {
      this.erroValidacao.set(falha);
      return;
    }

    // A planta usa as ocupações do dia para apontar, em cada sala, a próxima folga.
    this.carregarOcupacoes();

    const requisicao: BuscaSalasRequest = {
      data: this.data(),
      horaInicio: this.horaInicio(),
      horaFim: horaFinal(this.horaInicio(), this.duracao()),
      qntdPessoas: this.pessoas(),
    };

    this.erroValidacao.set(null);
    this.erroApi.set(null);
    this.carregando.set(true);

    this.salasService
      .buscarDisponiveis(requisicao)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (respostas) => {
          const livres = respostas.map((sala) => sala.nome);
          this.atualizarSelecao(livres);
          this.salas.set(resolverEstados(respostas));
          this.carregando.set(false);
        },
        error: (erro: unknown) => {
          this.salas.set([]);
          this.selecionada.set(null);
          this.carregando.set(false);
          this.erroApi.set(mensagemDeErro(erro));
        },
      });
  }

  private limparErroConfirmacao(): void {
    this.erroConfirmacao.set(null);
  }

  /**
   * Busca as ocupações do dia junto com o mapa, uma vez por data: a mesma janela
   * já serve a qualquer horário ou quantidade de pessoas ajustados na sequência.
   * Falha aqui degrada a dica para "ocupada neste horário", sem inventar horário.
   */
  private carregarOcupacoes(): void {
    const data = this.data();
    if (this.ocupacoesSalvas()?.data === data) {
      return;
    }

    this.ocupacoesSalvas.set({ data, itens: null });
    this.salasService
      .buscarOcupacoes(data)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (itens) => this.ocupacoesSalvas.set({ data, itens }),
        error: () => this.ocupacoesSalvas.set(null),
      });
  }

  /**
   * Devolve o painel ao estado inicial depois de uma reserva confirmada:
   * data de hoje e 1 pessoa, prontos para a próxima reserva.
   * A data é recalculada no momento porque `hoje` é fixo desde a abertura da tela.
   */
  private reiniciarPainel(): void {
    const hoje = hojeIso();
    this.data.set(ehFimDeSemana(hoje) ? proximoDiaUtilIso(hoje) : hoje);
    this.pessoas.set(1);
    this.tituloReuniao.set('');
    this.participantes.set([]);
    this.pesquisarParticipantes('');
    // A reserva nova muda as ocupações do dia, então as antigas não valem mais.

    this.ocupacoesSalvas.set(null);
    this.erroValidacao.set(null);
    this.limparErroConfirmacao();
  }

  private atualizarSelecao(livres: string[]): void {
    const atual = this.selecionada();
    if (!atual) {
      return;
    }

    const continua = livres.some((nome) => normalizarNome(nome) === normalizarNome(atual));
    if (!continua) {
      this.selecionada.set(null);
    }
  }

  private validar(): string | null {
    if (!this.data()) {
      return 'Informe a data da reserva.';
    }

    if (this.data() < this.hoje) {
      return 'A data não pode estar no passado.';
    }

    if (ehFimDeSemana(this.data())) {
      return 'Agendamentos são permitidos apenas de segunda a sexta.';
    }

    if (paraMinutos(this.horaInicio()) === null) {
      return 'Informe o horário inicial da reserva.';
    }

    if (fimDeJornada(this.horaInicio(), this.duracao())) {
      return 'O horário final precisa ficar dentro do mesmo dia.';
    }

    if (!Number.isInteger(this.pessoas()) || this.pessoas() < 1) {
      return 'A quantidade de pessoas deve ser ao menos 1.';
    }

    return null;
  }

  private mensagemDataAssistenteInvalida(mensagem: string): string {
    return `${mensagem} Agendamentos são permitidos apenas de segunda a sexta. Informe uma data útil.`;
  }
}

function horaFinal(inicio: string, duracao: number): string {
  return paraHora((paraMinutos(inicio) ?? 0) + duracao);
}

function mensagemToastReserva(data: string, horaInicio: string, horaFim: string): string {
  const [ano, mes, dia] = data.split('-');
  return `Reserva confirmada das ${horaInicio} às ${horaFim} ${dia}/${mes}/${ano.slice(-2)}`;
}
