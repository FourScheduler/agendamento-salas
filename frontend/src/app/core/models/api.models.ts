export interface ErroResposta {
  status: number;
  message: string;
  timestamp: string;
}

export interface ApiError {
  status: number;
  message: string;
}

export interface Sala {
  id: number;
  nome: string;
  disponivel: boolean;
  /** Capacidade em pessoas; nula quando a sala não limita as pessoas. */
  capacidade: number | null;

  localizacao: string;
  /** Sala restrita (Reunião Diretoria): reservável apenas pelo perfil ADMIN. */
  restrito?: boolean;

}

/** Janela ocupada por uma reserva confirmada em uma data. */
export interface OcupacaoSala {
  salaId: number;
  horaInicio: string;
  horaFim: string;
}

export interface BuscaSalasRequest {
  data: string;
  horaInicio: string;
  horaFim: string;
  qntdPessoas: number;
}

export type PerfilUsuario = 'USER' | 'ADMIN';

export interface Usuario {
  id: number;
  email: string;
  nome: string;
  perfilUsuario: PerfilUsuario;
}

export interface ParticipanteDiretorio {
  id: string;
  nome: string;
  email: string;
}

export interface CriaAgendamentoRequest {

  salaId: { id: number }[];
  data: string;
  horaInicio: string;
  horaFim: string;
  qntdPessoas: number;
  titulo?: string;
  participantes?: string[];
  /**

   * Cria a reserva em nome de outro usuário; somente ADMIN pode informar.
   * Nulo ou ausente usa o próprio usuário autenticado como solicitante.
   */
  usuarioIdSolicitante?: { id: number } | null;
}

export interface ConfirmacaoAgendamento {
  /** Texto opaco: número no fluxo legado, id do evento do calendário no Microsoft. */
  id: string;
  sala?: { id: number; nome: string };
  agendamentos?: { id: string; sala: { id: number; nome: string } }[];
  inicio: string;
  fim: string;
  status: string;
  solicitante: { id: number | null; nome: string; email: string };
}




export type StatusReserva =
  | 'RECEBENDO_SOLICITACAO'
  | 'INTERPRETANDO'
  | 'AGUARDANDO_INFORMACAO'
  | 'CONSULTANDO_DISPONIBILIDADE'
  | 'AGUARDANDO_ESCOLHA'
  | 'AGUARDANDO_CONFIRMACAO'
  | 'RESERVANDO'
  | 'CONFIRMADO'
  | 'CANCELADO'
  | 'ERRO';

export interface ReservaSala {
  id: number;
  nome: string;
  capacidade: number | null;
  localizacao: string;
}

export interface Reserva {
  /** Id do agendamento; necessário para ações como cancelar. */
  id?: string | number;
  salaId: ReservaSala;

  /** Compatibilidade temporária com respostas que usam `sala` em vez de `salaId`. */
  sala?: ReservaSala;
  dataAgendamento: string;
  dataCriacao: string;
  horaInicio: string;
  horaFim: string;
  /** Nulo nas reservas do calendário Microsoft: o Exchange não guarda esse dado. */
  qntdPessoas: number | null;
  titulo: string | null;
  status: StatusReserva;

}

export interface BuscaReservasRequest {
  dataInicio: string | null;
  dataFinal: string | null;
  statusAgendamento: StatusReserva | null;
  todosUsuarios: boolean;
}

export interface SugestaoSala {
  salaId: number;
  nome: string;
  capacidade: number;
  localizacao: string;
}

export interface IniciarConversa {
  conversaId: number;
  status: StatusReserva;
}

/** Resposta de cada etapa da conversa do assistente (orquestrador do backend). */
export interface OrquestradorResposta {
  conversaId: number;
  estado: StatusReserva;
  mensagem: string;
  sugestoes: SugestaoSala[];
  /** Estado interpretado da conversa; nulo enquanto o valor ainda não foi informado. */
  data: string | null;
  horaInicio: string | null;
  horaFim: string | null;
  qntdPessoas: number | null;
}
