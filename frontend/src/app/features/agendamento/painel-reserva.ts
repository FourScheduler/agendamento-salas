import {
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { Usuario, ParticipanteDiretorio } from '../../core/models/api.models';

import { SalaPlanta } from '../../core/data/mapa-mock';
import { dataCurta, paraHora, paraMinutos, rotuloDuracao as formatarDuracao } from '../../core/util/formatos';
import { CalendarioData } from '../../shared/calendario-data/calendario-data';

type CampoAberto = 'data' | 'horario' | 'duracao' | 'solicitante' | null;

const FIM_DO_DIA = 24 * 60;
const DURACAO_MINIMA = 15;
/** Máximo de sugestões mostradas na busca de solicitante. */
const LIMITE_SUGESTOES = 8;

/** Item da busca de solicitante; `id` 0 é o próprio administrador logado. */
interface SugestaoSolicitante {
  id: number;
  nome: string;
  email: string | null;
  proprio: boolean;
}

/** Texto comparável na busca: sem acento e em minúsculas. */
function normalizar(texto: string): string {
  return texto.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase();
}

@Component({
  selector: 'app-painel-reserva',
  imports: [CalendarioData],
  templateUrl: './painel-reserva.html',
  styleUrl: './painel-reserva.css',
})
export class PainelReserva {
  readonly sala = input<SalaPlanta | null>(null);
  /** Modo administrativo: várias salas escolhidas; vazio no modo comum. */
  readonly salas = input<SalaPlanta[]>([]);
  readonly permitirLimparSalas = input(false);

  readonly data = input<string>('');
  readonly dataMinima = input<string>('');
  readonly horaInicio = input<string>('');
  readonly duracao = input<number>(60);
  readonly pessoas = input<number>(1);
  readonly duracoes = input<number[]>([15, 30, 45, 60, 75, 90, 105, 120]);
  /** Modo stepper (admin): −/+ de 15 em 15 min em vez da lista de opções. */
  readonly stepperDuracao = input(false);
  /** Maior duração possível para o horário inicial; nulo quando não há limite. */
  readonly duracaoMaxima = input<number | null>(null);
  readonly equipamentos = input<boolean>(false);
  readonly autenticado = input<boolean>(false);
  readonly solicitante = input<string | null>(null);
  /** Modo administrativo: lista de usuários para escolher o solicitante. */
  readonly solicitantes = input<Usuario[]>([]);
  readonly solicitanteId = input<number | null>(null);
  readonly confirmando = input<boolean>(false);
  readonly tituloReuniao = input('');
  readonly participantes = input<ParticipanteDiretorio[]>([]);
  readonly sugestoesParticipantes = input<ParticipanteDiretorio[]>([]);
  readonly buscandoParticipantes = input(false);
  readonly erroParticipantes = input<string | null>(null);
  readonly tituloReuniaoAlterado = output<string>();
  readonly pesquisarParticipantes = output<string>();
  readonly participanteAdicionado = output<ParticipanteDiretorio>();
  readonly participanteRemovido = output<string>();
  readonly buscaParticipante = signal('');
  readonly listaParticipantesAberta = signal(false);

  procurarParticipante(texto: string): void {
    this.buscaParticipante.set(texto);
    this.listaParticipantesAberta.set(texto.trim().length >= 2);
    this.pesquisarParticipantes.emit(texto);
  }

  escolherParticipante(usuario: ParticipanteDiretorio): void {
    this.participanteAdicionado.emit(usuario);
    this.procurarParticipante('');
  }

  /** Mantém o resumo editável sem permitir confirmação antes da integração Graph. */
  readonly reservaIndisponivel = input<boolean>(false);

  readonly dataAlterada = output<string>();

  readonly horaAlterada = output<string>();
  readonly duracaoAlterada = output<number>();
  readonly pessoasAlterada = output<number>();
  readonly equipamentosAlterada = output<boolean>();
  readonly solicitanteAlterado = output<number>();
  readonly salaRemovida = output<string>();
  readonly salasLimpas = output<void>();

  readonly confirmar = output<void>();

  readonly campoAberto = signal<CampoAberto>(null);

  /** Texto digitado na busca de solicitante (modo administrativo). */
  readonly buscaSolicitante = signal('');
  /** Sugestão em destaque no teclado (-1: nenhuma). */
  readonly sugestaoAtiva = signal(-1);

  private readonly injector = inject(Injector);
  private readonly campoBusca = viewChild<ElementRef<HTMLInputElement>>('campoBusca');

  readonly rotuloData = computed(() => dataCurta(this.data()));
  readonly salasDoResumo = computed(() => {
    if (this.salas().length) return this.salas();
    const unica = this.sala();
    return unica ? [unica] : [];
  });

  /** Capacidade considerada: soma das salas no modo múltiplo, senão a sala única. */
  readonly maximo = computed(() => {
    const salas = this.salas();
    if (salas.length > 0) {
      // Sala sem capacidade não limita as pessoas.
      if (salas.some((sala) => sala.capacidade === null)) {
        return null;
      }

      return salas.reduce((total, sala) => total + (sala.capacidade ?? 0), 0);
    }

    return this.sala()?.capacidade ?? null;
  });

  readonly naCapacidade = computed(() => {
    const limite = this.maximo();
    return limite !== null && this.pessoas() >= limite;
  });

  readonly solicitarCadeira = computed(() => {
    if (this.pessoas() !== 5) {
      return false;
    }

    return this.salasDoResumo().some((sala) => [1, 2, 3].includes(sala.id));
  });

  readonly duracaoMinima = computed(() => this.duracao() <= DURACAO_MINIMA);

  readonly duracaoNoMaximo = computed(() => {
    const maximo = this.duracaoMaxima();
    return maximo !== null && this.duracao() >= maximo;
  });

  /** Atalhos do stepper: durações redondas até o máximo do dia. */
  readonly atalhosDuracao = computed(() => {
    const maximo = this.duracaoMaxima();
    const valores = [15, 30, 45, 60, 90, 120, 240].filter(
      (minutos) => maximo === null || minutos < maximo,
    );

    if (maximo !== null && maximo > 0) {
      valores.push(maximo);
    }

    return valores;
  });

  readonly temSala = computed(() => this.salasDoResumo().length > 0);

  readonly podeConfirmar = computed(
    () => this.temSala() && !this.confirmando() && !this.reservaIndisponivel(),
  );

  readonly notaConfirmacao = computed(() => {
    if (this.reservaIndisponivel()) {
      return 'Confirmação indisponível até a integração com Microsoft Graph.';
    }

    if (!this.autenticado()) {

      return 'Faça login para confirmar a reserva.';
    }

    if (!this.temSala()) {
      return 'Selecione uma sala no mapa para continuar.';
    }

    return 'Reserva de demonstração; nada é enviado ao Outlook.';
  });

  /** Solicitante escolhido no modo administrativo; nulo significa o próprio admin. */
  readonly solicitanteEscolhido = computed(
    () => this.solicitantes().find((item) => item.id === this.solicitanteId())?.nome ?? null,
  );

  /**
   * Sugestões da busca por nome ou e-mail (sem acento/maiúsculas). O administrador
   * logado vem como primeiro item, marcado como `(eu mesmo)`, para não depender de
   * rolagem nem se repetir na lista.
   */
  readonly sugestoesSolicitante = computed<SugestaoSolicitante[]>(() => {
    const termo = normalizar(this.buscaSolicitante().trim());
    const nomeProprio = (this.solicitante() ?? '').trim();
    const proprio: SugestaoSolicitante = {
      id: 0,
      nome: nomeProprio || 'Eu mesmo',
      email: null,
      proprio: true,
    };

    const outros = this.solicitantes()
      .filter((usuario) => normalizar(usuario.nome) !== normalizar(nomeProprio))
      .map<SugestaoSolicitante>((usuario) => ({
        id: usuario.id,
        nome: usuario.nome,
        email: usuario.email,
        proprio: false,
      }));

    const casaComTermo = (item: SugestaoSolicitante) =>
      normalizar(item.nome).includes(termo) ||
      (item.email !== null && normalizar(item.email).includes(termo));

    const sugestoes: SugestaoSolicitante[] = casaComTermo(proprio) ? [proprio] : [];
    sugestoes.push(...outros.filter(casaComTermo).slice(0, LIMITE_SUGESTOES - sugestoes.length));

    return sugestoes;
  });

  /** Id da sugestão em destaque, para o aria-activedescendant do campo. */
  readonly sugestaoAtivaId = computed(() => {
    const sugestao = this.sugestoesSolicitante()[this.sugestaoAtiva()];
    return sugestao ? `sugestao-solicitante-${sugestao.id}` : null;
  });

  readonly horaFim = computed(() => {
    const inicio = paraMinutos(this.horaInicio());
    if (inicio === null) {
      return '--:--';
    }

    return paraHora(Math.min(inicio + this.duracao(), FIM_DO_DIA));
  });

  alternar(campo: Exclude<CampoAberto, null>): void {
    const abrindo = this.campoAberto() !== campo;
    this.campoAberto.set(abrindo ? campo : null);

    if (abrindo && campo === 'solicitante') {
      // Abre com o nome já escolhido selecionado: basta digitar para trocar.
      this.buscaSolicitante.set(this.solicitanteEscolhido() ?? '');
      this.sugestaoAtiva.set(-1);

      afterNextRender(
        () => {
          const campoBusca = this.campoBusca()?.nativeElement;
          campoBusca?.focus();
          campoBusca?.select();
        },
        { injector: this.injector },
      );
    }
  }

  /** Filtra a lista de usuários por nome ou e-mail enquanto o admin digita. */
  buscarSolicitante(texto: string): void {
    this.buscaSolicitante.set(texto);
    this.sugestaoAtiva.set(this.sugestoesSolicitante().length > 0 ? 0 : -1);
  }

  /** Escolhe um usuário da lista; `0` representa o próprio administrador. */
  escolherSolicitante(id: number): void {
    this.solicitanteAlterado.emit(id);
    this.campoAberto.set(null);
  }

  /** Setas, Enter e Esc na lista de sugestões do solicitante. */
  teclaSolicitante(evento: KeyboardEvent): void {
    const sugestoes = this.sugestoesSolicitante();

    switch (evento.key) {
      case 'ArrowDown':
        this.sugestaoAtiva.update((indice) => Math.min(indice + 1, sugestoes.length - 1));
        evento.preventDefault();
        break;
      case 'ArrowUp':
        this.sugestaoAtiva.update((indice) => Math.max(indice - 1, -1));
        evento.preventDefault();
        break;
      case 'Enter': {
        const indice = this.sugestaoAtiva() >= 0 ? this.sugestaoAtiva() : sugestoes.length === 1 ? 0 : -1;
        const sugestao = sugestoes[indice];
        if (sugestao) {
          this.escolherSolicitante(sugestao.id);
          evento.preventDefault();
        }
        break;
      }
      case 'Escape':
        this.campoAberto.set(null);
        evento.preventDefault();
        break;
    }
  }

  mudarPessoas(delta: number): void {
    const limite = this.maximo();
    const alvo = this.pessoas() + delta;
    const valor = Math.max(1, limite === null ? alvo : Math.min(alvo, limite));

    if (valor !== this.pessoas()) {
      this.pessoasAlterada.emit(valor);
    }
  }

  /** Passo do stepper de duração: +/− 15 minutos, respeitando o fim do dia. */
  mudarDuracao(delta: number): void {
    const maximo = this.duracaoMaxima();
    const alvo = this.duracao() + delta;
    const valor = Math.max(DURACAO_MINIMA, maximo === null ? alvo : Math.min(alvo, maximo));

    if (valor !== this.duracao()) {
      this.duracaoAlterada.emit(valor);
    }
  }

  /** Aplica um atalho de duração do stepper (ex.: "2 h" ou "Dia inteiro"). */
  aplicarDuracao(minutos: number): void {
    if (minutos !== this.duracao()) {
      this.duracaoAlterada.emit(minutos);
    }
  }

  caixaMarcada(evento: Event): boolean {
    return (evento.target as HTMLInputElement).checked;
  }

  valorDoCampo(evento: Event): string {
    return (evento.target as HTMLInputElement).value;
  }

  valorNumerico(evento: Event): number {
    return Number(this.valorDoCampo(evento));
  }

  rotuloDuracao(minutos: number): string {
    return formatarDuracao(minutos);
  }

  /** Último atalho do stepper é o dia cheio a partir do horário inicial. */
  rotuloAtalhoDuracao(minutos: number): string {
    return minutos === this.duracaoMaxima() ? 'Dia inteiro' : formatarDuracao(minutos);
  }

  /** Capacidade em texto; sala sem capacidade não tem limite de pessoas. */
  rotuloCapacidade(sala: SalaPlanta): string {
    if (sala.capacidade === null) {
      return 'Eventos';
    }

    return sala.capacidade === 1 ? 'Até 1 pessoa' : `Até ${sala.capacidade} pessoas`;

  }
}
