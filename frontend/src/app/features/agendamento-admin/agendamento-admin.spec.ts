import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { AgendamentoAdmin } from './agendamento-admin';
import { AuthService } from '../../core/services/auth.service';
import { apiErrorInterceptor } from '../../core/http/api-error';
import { authInterceptor } from '../../core/http/auth-interceptor';
import { environment } from '../../../environments/environment';
import { ToastService } from '../../shared/toast/toast';
import { vi } from 'vitest';

function aguardarMicrotarefas(): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, 0));
}

/** Entra como administrador pelo login real, o caminho da tela admin. */
async function entrarComoAdmin(httpMock: HttpTestingController): Promise<void> {
  const login = TestBed.inject(AuthService).entrar('admin@teste.com', '123456');
  httpMock.expectOne(`${environment.apiUrl}/auth/login`).flush('token-admin');
  await aguardarMicrotarefas();
  httpMock.expectOne(`${environment.apiUrl}/api/usuarios/me`).flush({
    id: 1,
    nome: 'Administrador Principal',
    email: 'admin@teste.com',
    perfilUsuario: 'ADMIN',
  });
  await login;
}

describe('AgendamentoAdmin', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    window.localStorage.clear();
    await TestBed.configureTestingModule({
      imports: [AgendamentoAdmin],
      providers: [
        provideHttpClient(withInterceptors([authInterceptor, apiErrorInterceptor])),
        provideHttpClientTesting(),
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    vi.useRealTimers();
    httpMock.verify();
    window.localStorage.clear();
  });

  function chamadaDeBusca() {
    return httpMock.expectOne((requisicao) => requisicao.url.includes('/api/salas/disponiveis'));
  }

  function chamadaDeOcupacoes() {
    return httpMock.expectOne((requisicao) => requisicao.url.includes('/api/salas/ocupacoes'));
  }

  /**
   * Limpa as ocupações pendentes da planta. Só existem quando a data muda ou depois
   * de uma reserva nova, então nem toda busca traz esse segundo GET.
   */
  function responderOcupacoes() {
    httpMock
      .match((requisicao) => requisicao.url.includes('/api/salas/ocupacoes'))
      .forEach((chamada) => chamada.flush([]));
  }

  function chamadaDeUsuarios() {
    return httpMock.expectOne(`${environment.apiUrl}/api/usuarios`);
  }

  /**
   * Monta a tela e responde a carga inicial de usuários e as ocupações do dia.
   * A busca de salas fica pendente de propósito: cada teste a responde com
   * `responder(...)`, como no spec do agendamento comum.
   */
  function iniciar(usuarios: unknown[] = []) {
    const fixture = TestBed.createComponent(AgendamentoAdmin);
    // Fixa um horário válido para a validação de fim de jornada não abortar a busca.
    fixture.componentInstance.horaInicio.set('09:00');
    fixture.detectChanges();
    chamadaDeOcupacoes().flush([]);
    chamadaDeUsuarios().flush(usuarios);
    return fixture;
  }

  function responder(salas: { id: number; nome: string; capacidade: number | null }[]) {
    chamadaDeBusca().flush(
      salas.map((sala) => ({ ...sala, disponivel: true, localizacao: 'Tamboré' })),
    );
  }

  it('should create the component and load rooms and users', () => {
    const fixture = iniciar();
    expect(fixture.componentInstance).toBeTruthy();
    expect(chamadaDeBusca().request.method).toBe('GET');
  });

  it('abre a tela administrativa sem o aviso de regras de Facilities', async () => {
    await entrarComoAdmin(httpMock);
    const fixture = iniciar();
    responder([]);
    expect(fixture.nativeElement.querySelector('app-aviso-regras-salas')).toBeNull();
  });

  it.each([
    ['2026-11-21T10:15:00', '2026-11-23', '08:00'],
    ['2026-11-22T23:45:00', '2026-11-23', '08:00'],
    ['2026-01-31T23:45:00', '2026-02-02', '08:00'],
    ['2023-12-31T23:45:00', '2024-01-01', '08:00'],
    ['2026-11-23T10:15:00', '2026-11-23', '11:00'],
    ['2026-11-20T10:00:00', '2026-11-20', '10:00'],
  ])('should initialize availability opened at %s for %s at %s', (agora, data, horaInicio) => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date(agora));
    const fixture = TestBed.createComponent(AgendamentoAdmin);

    fixture.detectChanges();

    const componente = fixture.componentInstance;
    expect(componente.data()).toBe(data);
    expect(componente.horaInicio()).toBe(horaInicio);
    expect(componente.duracao()).toBe(60);
    expect(componente.pessoas()).toBe(1);
    expect(componente.erroValidacao()).toBeNull();
    expect((fixture.nativeElement as HTMLElement).querySelector('app-painel-reserva')?.textContent)
      .toContain(horaInicio);
    const busca = chamadaDeBusca();
    expect(busca.request.params.get('data')).toBe(data);
    expect(busca.request.params.get('horaInicio')).toBe(horaInicio);
    expect(busca.request.params.get('horaFim')).toBe(
      `${String(Number(horaInicio.slice(0, 2)) + 1).padStart(2, '0')}:00`,
    );
    busca.flush([]);
    const ocupacoes = chamadaDeOcupacoes();
    expect(ocupacoes.request.params.get('data')).toBe(data);
    ocupacoes.flush([]);
    chamadaDeUsuarios().flush([]);
  });

  it('should reject a weekend date update without searching availability', () => {
    const fixture = iniciar();
    responder([]);
    const componente = fixture.componentInstance;
    const dataInicial = componente.data();

    componente.atualizarData('2026-11-21');

    expect(componente.data()).toBe(dataInicial);
    expect(componente.erroValidacao()).toContain('segunda a sexta');
    expect(httpMock.match((requisicao) => requisicao.url.includes('/api/salas/disponiveis')))
      .toHaveLength(0);
  });

  it('should render the same map and panel layout of the common screen', async () => {
    const fixture = iniciar();
    responder([]);
    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('h1')?.textContent).toContain('Escolha as salas');
    expect(compiled.textContent).not.toContain('Acesso restrito a administradores');
    expect(compiled.querySelector('app-mapa-salas')).toBeTruthy();
    expect(compiled.querySelector('app-painel-reserva')).toBeTruthy();
    // A tela administrativa não tem assistente.
    expect(compiled.querySelector('app-assistente-ia')).toBeNull();
  });

  it('should offer duration options covering the rest of the day', async () => {
    const fixture = iniciar();
    responder([]);
    await fixture.whenStable();

    // Início fixo em 09:00: o dia tem opções até 23:45 e nada que passe da meia-noite.
    const opcoes = fixture.componentInstance.duracoes();
    expect(opcoes).toEqual(Array.from({ length: 59 }, (_, indice) => (indice + 1) * 15));
    expect(opcoes).toContain(180);
    expect(opcoes).toContain(240);
    expect(opcoes).toContain(720); // 12 horas
    expect(opcoes).toContain(870); // 09:00 + 870 min = 23:30
    expect(fixture.componentInstance.duracaoMaxima()).toBe(885);
    expect(opcoes).not.toContain(900); // 09:00 + 900 min = 24:00, fora do dia
  });

  it('should reduce the duration when a new start would end after midnight', async () => {
    const fixture = iniciar();
    responder([]);
    await fixture.whenStable();

    const componente = fixture.componentInstance;
    componente.duracao.set(870); // válido às 09:00
    componente.atualizarHora('16:00');
    responder([]);

    expect(componente.duracao()).toBe(465); // 16:00 + 465 min = 23:45
    expect(componente.erroValidacao()).toBeNull();
  });

  it.each([
    ['23:00', [15, 30, 45], 45],
    ['23:30', [15], 15],
    ['23:45', [], null],
  ])('should keep durations before midnight at %s', (inicio, opcoes, maxima) => {
    const componente = TestBed.createComponent(AgendamentoAdmin).componentInstance;
    componente.horaInicio.set(inicio);

    expect(componente.duracoes()).toEqual(opcoes);
    expect(componente.duracaoMaxima()).toBe(maxima);
  });

  it.each([
    [15, '09:15'],
    [45, '09:45'],
    [90, '10:30'],
  ])('should search rooms for %i minutes in ADMIN mode', (duracao, fim) => {
    const fixture = iniciar();
    responder([]);

    fixture.componentInstance.atualizarDuracao(duracao);

    const chamada = chamadaDeBusca();
    expect(chamada.request.params.get('horaInicio')).toBe('09:00');
    expect(chamada.request.params.get('horaFim')).toBe(fim);
    chamada.flush([]);
    expect(fixture.componentInstance.erroValidacao()).toBeNull();
  });

  it('should show the empty state when no room is free', async () => {
    const fixture = iniciar();
    responder([]);
    await fixture.whenStable();
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).querySelector('app-vazio')).toBeTruthy();
  });

  it('should toggle multiple rooms in the summary', async () => {
    const fixture = iniciar();
    responder([
      { id: 1, nome: 'Sala 01', capacidade: 5 },
      { id: 2, nome: 'Sala 02', capacidade: 5 },
      { id: 5, nome: 'Componivel 01', capacidade: 8 },
    ]);
    await fixture.whenStable();
    fixture.detectChanges();

    const componente = fixture.componentInstance;
    componente.alternarSala('Sala 01');
    componente.alternarSala('Componivel 01');

    expect(componente.selecionadas()).toEqual(['Sala 01', 'Componivel 01']);
    expect(componente.salasEscolhidas().length).toBe(2);
    expect(componente.capacidadeTotal()).toBe(13);

    // Clicar de novo na sala escolhida devolve o estado anterior.
    componente.alternarSala('Sala 01');
    expect(componente.selecionadas()).toEqual(['Componivel 01']);
  });

  it('remove somente a sala escolhida no resumo e sincroniza o mapa', async () => {
    const fixture = iniciar();
    responder([
      { id: 1, nome: 'Sala 01', capacidade: 5 },
      { id: 2, nome: 'Sala 02', capacidade: 5 },
    ]);
    await fixture.whenStable();
    fixture.componentInstance.alternarSala('Sala 01');
    fixture.componentInstance.alternarSala('Sala 02');
    fixture.detectChanges();
    const pagina = fixture.nativeElement as HTMLElement;
    pagina.querySelector<HTMLButtonElement>('button[aria-label="Remover sala Sala 01"]')!.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.selecionadas()).toEqual(['Sala 02']);
    expect(pagina.querySelectorAll('.resumo__salaNome')).toHaveLength(1);
    const sala = Array.from(pagina.querySelectorAll<HTMLButtonElement>('button.sala'))
      .find((botao) => botao.querySelector('.sala__nome')?.textContent === 'Sala 01')!;
    expect(sala.getAttribute('aria-pressed')).toBe('false');
    pagina.querySelector<HTMLButtonElement>('button[aria-label="Remover sala Sala 02"]')!.click();
    fixture.detectChanges();
    expect(pagina.querySelector('.resumo__sala')).toBeNull();
  });

  it('limpa todas as salas pelo resumo sem alterar os dados da reserva', async () => {
    const fixture = iniciar();
    responder([
      { id: 1, nome: 'Sala 01', capacidade: 5 },
      { id: 2, nome: 'Sala 02', capacidade: 5 },
    ]);
    await fixture.whenStable();
    const componente = fixture.componentInstance;
    componente.alternarSala('Sala 01');
    componente.alternarSala('Sala 02');
    fixture.detectChanges();
    const dados = [componente.data(), componente.horaInicio(), componente.duracao(),
      componente.pessoas(), componente.equipamentos(), componente.solicitanteId()];
    const pagina = fixture.nativeElement as HTMLElement;
    pagina.querySelector<HTMLButtonElement>('.resumo__limpar')!.click();
    fixture.detectChanges();

    expect(componente.selecionadas()).toEqual([]);
    expect(componente.salasEscolhidas()).toEqual([]);
    expect(pagina.querySelector('.resumo__sala')).toBeNull();
    expect(pagina.querySelector('.resumo__limpar')).toBeNull();
    expect(pagina.querySelector('button.sala[aria-pressed="true"]')).toBeNull();
    expect([componente.data(), componente.horaInicio(), componente.duracao(),
      componente.pessoas(), componente.equipamentos(), componente.solicitanteId()]).toEqual(dados);

    componente.alternarSala('Sala 01');
    componente.confirmando.set(true);
    componente.limparSalas();
    expect(componente.selecionadas()).toEqual(['Sala 01']);
  });

  it('should mark every chosen room on the map', async () => {

    const fixture = iniciar();
    responder([
      { id: 1, nome: 'Sala 01', capacidade: 4 },
      { id: 2, nome: 'Sala 02', capacidade: 4 },
    ]);
    await fixture.whenStable();
    fixture.detectChanges();

    const mapa = fixture.nativeElement as HTMLElement;
    const livres = Array.from(mapa.querySelectorAll<HTMLButtonElement>('button.sala')).filter(
      (sala) => sala.getAttribute('aria-disabled') !== 'true',
    );

    livres[0].click();
    livres[1].click();
    fixture.detectChanges();

    const marcadas = Array.from(mapa.querySelectorAll<HTMLButtonElement>('button.sala')).filter(
      (sala) => sala.getAttribute('aria-pressed') === 'true',
    );
    expect(marcadas.length).toBe(2);
    expect(fixture.componentInstance.selecionadas().length).toBe(2);

    livres[0].click();
    fixture.detectChanges();
    expect(livres[0].getAttribute('aria-pressed')).toBe('false');
    expect(livres[1].getAttribute('aria-pressed')).toBe('true');
    expect(fixture.componentInstance.selecionadas().length).toBe(1);
    expect(mapa.querySelectorAll('.resumo__salaNome')).toHaveLength(1);
  });

  it('remove pelo cartão, sincroniza a planta e ajusta a capacidade após retirar cada sala', async () => {

    await entrarComoAdmin(httpMock);
    const fixture = iniciar();
    const salas = [
      { id: 1, nome: 'Sala 01', capacidade: 5 },
      { id: 5, nome: 'Componivel 01', capacidade: 8 },
      { id: 4, nome: 'Sala Focus', capacidade: 2 },
    ];

    responder(salas);
    fixture.detectChanges();
    const pagina = fixture.nativeElement as HTMLElement;
    // A planta é redesenhada a cada busca; por isso os botões são procurados de novo a cada uso.
    const botaoMapa = (nome: string) =>
      Array.from(pagina.querySelectorAll<HTMLButtonElement>('button.sala')).find(

        (botao) =>
          botao.querySelector('.sala__nome')?.textContent === nome ||
          // As componíveis mostram "Comp. 01" no cartão e trazem o nome completo no aria-label.
          botao.getAttribute('aria-label')?.startsWith(`${nome} ·`),
      )!;

    const remover = (nome: string) => {
      pagina.querySelector<HTMLButtonElement>(`button[aria-label="Remover sala ${nome}"]`)!.click();
      fixture.detectChanges();
    };
    for (const sala of salas) {
      botaoMapa(sala.nome).click();
      fixture.detectChanges();
    }
    const componente = fixture.componentInstance;
    componente.pessoas.set(12);
    remover('Componivel 01');
    // Soma 5 + 2 = 7 pessoas: o total encolhe e a quantidade acompanha.
    expect(componente.selecionadas()).toEqual(['Sala 01', 'Sala Focus']);
    expect(componente.capacidadeTotal()).toBe(7);
    expect(componente.pessoas()).toBe(7);
    responder(salas);
    fixture.detectChanges();
    expect(botaoMapa('Componivel 01').getAttribute('aria-pressed')).toBe('false');
    remover('Sala Focus');

    responder(salas);

    fixture.detectChanges();
    expect(componente.capacidadeTotal()).toBe(5);
    expect(componente.pessoas()).toBe(5);
    expect(pagina.querySelector('.resumo__salaNome')?.textContent).toBe('Sala 01');
    remover('Sala 01');
    expect(pagina.querySelector('.resumo__sala')).toBeNull();
    expect(pagina.querySelector('button.sala[aria-pressed="true"]')).toBeNull();
    expect(pagina.querySelector<HTMLButtonElement>('.resumo__confirmar')!.disabled).toBe(true);
  });

  it('should offer a requester search that filters by name or email', async () => {
    const fixture = iniciar([
      { id: 1, nome: 'Administrador Principal', email: 'admin@teste.com', perfilUsuario: 'ADMIN' },
      { id: 3, nome: 'Usuario Teste Um', email: 'usuario@teste.com', perfilUsuario: 'USER' },
    ]);
    responder([]);
    await fixture.whenStable();
    fixture.detectChanges();

    const painel = (fixture.nativeElement as HTMLElement).querySelector('app-painel-reserva')!;
    const botao = Array.from(painel.querySelectorAll<HTMLButtonElement>('button.linha__botao'))
      .find((item) => item.textContent?.includes('Solicitante'));
    expect(botao).toBeTruthy();

    botao?.click();
    fixture.detectChanges();

    // Em vez de um <select> com todos os usuários, o admin digita nome ou e-mail.
    const campo = painel.querySelector<HTMLInputElement>('#resumo-solicitante');
    expect(campo).toBeTruthy();
    expect(campo?.placeholder).toContain('nome ou e-mail');

    campo!.value = 'usuario';
    campo!.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const sugestoes = painel.querySelectorAll('[role="option"]');
    expect(sugestoes.length).toBe(1);
    expect(sugestoes[0].textContent).toContain('Usuario Teste Um');
  });

  it('should confirm a reservation with several rooms and the chosen requester', async () => {
    const fixture = iniciar([
      { id: 1, nome: 'Administrador Principal', email: 'admin@teste.com', perfilUsuario: 'ADMIN' },
      { id: 3, nome: 'Usuario Teste Um', email: 'usuario@teste.com', perfilUsuario: 'USER' },
    ]);
    responder([
      { id: 1, nome: 'Sala 01', capacidade: 4 },
      { id: 2, nome: 'Sala 02', capacidade: 5 },
      { id: 5, nome: 'Componivel 01', capacidade: 8 },
    ]);
    await fixture.whenStable();

    const componente = fixture.componentInstance;
    componente.alternarSala('Sala 01');
    componente.alternarSala('Componivel 01');
    componente.duracao.set(180);
    componente.alternarSala('Sala 02');
    fixture.detectChanges();
    fixture.nativeElement.querySelector('button[aria-label="Remover sala Sala 02"]').click();
    componente.selecionarSolicitante(3);

    await entrarComoAdmin(httpMock);

    const promessa = componente.confirmar();

    const chamada = httpMock.expectOne(`${environment.apiUrl}/api/agendamento`);
    expect(chamada.request.method).toBe('POST');
    expect(chamada.request.body).toMatchObject({
      salaId: [{ id: 1 }, { id: 5 }],
      horaInicio: '09:00',
      horaFim: '12:00',
      qntdPessoas: 1,
      titulo: 'Reunião - 2 salas integradas',
      usuarioIdSolicitante: { id: 3 },
    });

    chamada.flush({
      id: 10,
      sala: { id: 1, nome: 'Sala 01' },
      inicio: '09:00:00',
      fim: '12:00:00',
      status: 'CONFIRMADO',
      solicitante: { id: 3, nome: 'Usuario Teste Um', email: 'usuario@teste.com' },
      agendamentos: [
        { id: 10, sala: { id: 1, nome: 'Sala 01' } },
        { id: 11, sala: { id: 5, nome: 'Componivel 01' } },
      ],
    });

    await promessa;

    expect(componente.selecionadas()).toEqual([]);

    // A confirmação recarrega as ocupações e a lista de salas livres.
    responderOcupacoes();
    responder([]);
    await fixture.whenStable();
  });

  it('should ask for login when confirming while unauthenticated', async () => {
    const fixture = iniciar();
    responder([{ id: 1, nome: 'Sala 01', capacidade: 4 }]);
    await fixture.whenStable();

    fixture.componentInstance.alternarSala('Sala 01');
    fixture.detectChanges();
    const botao = (fixture.nativeElement as HTMLElement)
      .querySelector<HTMLButtonElement>('.resumo__confirmar')!;
    expect(botao.disabled).toBe(false);
    botao.click();
    await fixture.whenStable();

    expect(fixture.componentInstance.erroConfirmacao()).toContain('Faça login');
    expect(TestBed.inject(ToastService).toasts()[0]).toMatchObject({
      tipo: 'erro',
      titulo: 'Token ausente ou inválido. Faça login novamente.',
    });
    expect(httpMock.match(`${environment.apiUrl}/api/agendamento`).length).toBe(0);
  });

  it('exibe aviso vermelho ao confirmar com token inválido', async () => {
    await entrarComoAdmin(httpMock);
    const fixture = iniciar();
    responder([{ id: 1, nome: 'Sala 01', capacidade: 4 }]);
    fixture.componentInstance.alternarSala('Sala 01');
    const promessa = fixture.componentInstance.confirmar();
    httpMock.expectOne(`${environment.apiUrl}/api/agendamento`).flush(
      { status: 401, message: 'Token ausente ou inválido. Faça login novamente.' },
      { status: 401, statusText: 'Unauthorized' },
    );
    await promessa;
    expect(TestBed.inject(ToastService).toasts()[0]).toMatchObject({
      tipo: 'erro',
      titulo: 'Token ausente ou inválido. Faça login novamente.',
    });
    expect(fixture.componentInstance.selecionadas()).toEqual(['Sala 01']);
  });

  it('should keep only rooms still free after a new search', async () => {
    const fixture = iniciar();
    responder([
      { id: 1, nome: 'Sala 01', capacidade: 4 },
      { id: 2, nome: 'Sala 02', capacidade: 4 },
    ]);
    await fixture.whenStable();

    const componente = fixture.componentInstance;
    componente.alternarSala('Sala 01');

    componente.atualizarHora('15:00');
    responder([{ id: 2, nome: 'Sala 02', capacidade: 4 }]);

    expect(componente.selecionadas()).toEqual([]);
  });
});
