import { TestBed } from '@angular/core/testing';
import { Component } from '@angular/core';
import { provideRouter } from '@angular/router';

import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Agendamento } from './agendamento';
import { AuthService } from '../../core/services/auth.service';
import { apiErrorInterceptor } from '../../core/http/api-error';
import { authInterceptor } from '../../core/http/auth-interceptor';
import { RespostaAssistente } from '../../shared/assistente-ia/assistente-ia';
import { ToastService } from '../../shared/toast/toast';
import { environment } from '../../../environments/environment';
import { hojeIso, paraIso } from '../../core/util/formatos';
import { vi } from 'vitest';

function aguardarMicrotarefas(): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, 0));
}

function proximaDataDeFimDeSemana(dia: 0 | 6): string {
  const data = new Date();
  do {
    data.setDate(data.getDate() + 1);
  } while (data.getDay() !== dia);

  const mes = String(data.getMonth() + 1).padStart(2, '0');
  const diaDoMes = String(data.getDate()).padStart(2, '0');
  return `${data.getFullYear()}-${mes}-${diaDoMes}`;
}

async function entrarUsuarioComum(httpMock: HttpTestingController): Promise<void> {
  const login = TestBed.inject(AuthService).concluirLoginMicrosoft();
  httpMock.expectOne('/api/auth/sso/sessao').flush('token-jwt-123');

  await aguardarMicrotarefas();
  httpMock.expectOne(`${environment.apiUrl}/api/usuarios/me`).flush({
    id: 3,
    nome: 'Usuario Teste Um',
    email: 'usuario@teste.com',
    perfilUsuario: 'USER',
  });
  await login;
}

@Component({ template: '' })
class RotaLoginTeste {}

describe('Agendamento', () => {

  let httpMock: HttpTestingController;

  // O jsdom ainda não implementa a abertura modal nativa do navegador.
  beforeAll(() => {
    Object.defineProperty(HTMLDialogElement.prototype, 'showModal', {
      configurable: true,
      value(this: HTMLDialogElement) { this.open = true; },
    });
  });

  afterAll(() => Reflect.deleteProperty(HTMLDialogElement.prototype, 'showModal'));

  beforeEach(async () => {
    window.localStorage.clear();
    window.sessionStorage.clear();
    await TestBed.configureTestingModule({
      imports: [Agendamento],
      providers: [
        provideRouter([{ path: 'login', component: RotaLoginTeste }]),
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
    window.sessionStorage.clear();
  });

  function iniciar() {
    const fixture = TestBed.createComponent(Agendamento);
    // Fixa um horário válido: proximaHoraCheia() usa o relógio real e, perto do fim do
    // dia, a validação de fimDeJornada aborta a busca antes de qualquer requisição.
    fixture.componentInstance.horaInicio.set('09:00');
    fixture.detectChanges();
    // Toda busca carrega as ocupações do dia junto com o mapa.
    chamadaDeOcupacoes().flush([]);
    return fixture;
  }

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

  function responder(salas: { id: number; nome: string }[]) {
    const chamada = chamadaDeBusca();
    expect(chamada.request.method).toBe('GET');
    chamada.flush(
      salas.map((sala) => ({
        ...sala,
        disponivel: true,
        capacidade: 6,
        localizacao: 'Tamboré',
      })),
    );
  }

  it('should create the component', () => {
    const fixture = iniciar();
    expect(fixture.componentInstance).toBeTruthy();
    expect(chamadaDeBusca().request.method).toBe('GET');
  });

  it('reserva pelo calendário no login Microsoft e avisa quando a sala ainda não respondeu', async () => {
    localStorage.setItem('fourscheduler.token', 'token-microsoft');
    localStorage.setItem('fourscheduler.origem', 'microsoft');
    localStorage.setItem('fourscheduler.usuario', 'Usuária Microsoft');
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    await fixture.whenStable();
    fixture.componentInstance.selecionar('Sala 02');

    const promessa = fixture.componentInstance.confirmarReserva();
    const chamada = httpMock.expectOne(`${environment.apiUrl}/api/agendamento`);
    expect(chamada.request.method).toBe('POST');
    chamada.flush({
      id: 'AAMkAGI2TG93AAA=',
      sala: { id: 2, nome: 'Sala 02' },
      inicio: '09:00:00',
      fim: '10:00:00',
      status: 'AGUARDANDO_CONFIRMACAO',
      solicitante: { id: null, nome: 'Usuária Microsoft', email: 'usuaria@foursys.com.br' },
    });

    const texto = await promessa;
    expect(texto).toContain('Reserva solicitada para Sala 02');
    expect(texto).toContain('Aguardando a confirmação da sala');
    expect(texto).not.toContain('AAMkAGI2TG93AAA=');

    responderOcupacoes();
    responder([]);
    await fixture.whenStable();
  });

  it('mostra o resumo e o assistente no login Microsoft', async () => {


    localStorage.setItem('fourscheduler.token', 'token-microsoft');
    localStorage.setItem('fourscheduler.origem', 'microsoft');
    localStorage.setItem('fourscheduler.usuario', 'Usuária Microsoft');
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    fixture.detectChanges();
    const pagina = fixture.nativeElement as HTMLElement;
    pagina.querySelector<HTMLButtonElement>('button.sala[aria-pressed="false"]')!.click();

    fixture.detectChanges();

    expect(pagina.querySelector('.resumo__salaNome')?.textContent).toBe('Sala 02');
    expect(pagina.querySelector<HTMLButtonElement>('.resumo__confirmar')?.disabled).toBe(false);
    expect(pagina.querySelector('app-assistente-ia')).not.toBeNull();
    expect(pagina.textContent).not.toContain('aguarda a integração');
  });



  it('permite ao USER retirar a sala pelo X e mantém os filtros para a próxima escolha', async () => {

    await entrarUsuarioComum(httpMock);
    TestBed.inject(AuthService).fecharAvisoRegras();
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    const componente = fixture.componentInstance;
    componente.duracao.set(45);
    componente.pessoas.set(3);
    componente.equipamentos.set(true);
    fixture.detectChanges();
    const pagina = fixture.nativeElement as HTMLElement;
    const sala = pagina.querySelector<HTMLButtonElement>('button.sala[aria-pressed="false"]')!;
    const confirmar = pagina.querySelector<HTMLButtonElement>('.resumo__confirmar')!;
    sala.click();
    fixture.detectChanges();
    expect(confirmar.disabled).toBe(false);
    const data = componente.data();
    const hora = componente.horaInicio();
    pagina.querySelector<HTMLButtonElement>('button[aria-label="Remover sala Sala 02"]')!.click();
    fixture.detectChanges();
    expect(sala.getAttribute('aria-pressed')).toBe('false');
    expect(pagina.querySelector('.resumo__sala')).toBeNull();
    expect(confirmar.disabled).toBe(true);
    expect([componente.data(), componente.horaInicio(), componente.duracao(), componente.pessoas(), componente.equipamentos()])
      .toEqual([data, hora, 45, 3, true]);
    sala.click();
    fixture.detectChanges();
    expect(confirmar.disabled).toBe(false);
    expect(pagina.querySelector('.resumo__salaNome')?.textContent).toBe('Sala 02');
  });

  it('desmarca a sala ao clicar novamente no mapa e preserva os filtros', async () => {
    await entrarUsuarioComum(httpMock);
    TestBed.inject(AuthService).fecharAvisoRegras();
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }, { id: 3, nome: 'Sala 03' }]);
    const componente = fixture.componentInstance;
    componente.duracao.set(45);
    componente.pessoas.set(3);
    componente.equipamentos.set(true);
    fixture.detectChanges();

    const pagina = fixture.nativeElement as HTMLElement;
    const botoes = Array.from(pagina.querySelectorAll<HTMLButtonElement>('button.sala'));
    const sala = botoes.find((botao) => botao.querySelector('.sala__nome')?.textContent === 'Sala 02')!;
    const outra = botoes.find((botao) => botao.querySelector('.sala__nome')?.textContent === 'Sala 03')!;
    const confirmar = pagina.querySelector<HTMLButtonElement>('.resumo__confirmar')!;
    const data = componente.data();
    const hora = componente.horaInicio();

    sala.click();
    fixture.detectChanges();
    expect(sala.getAttribute('aria-pressed')).toBe('true');
    expect(confirmar.disabled).toBe(false);

    componente.confirmando.set(true);
    sala.click();
    expect(componente.selecionada()).toBe('Sala 02');
    componente.confirmando.set(false);

    sala.click();
    fixture.detectChanges();
    expect(sala.getAttribute('aria-pressed')).toBe('false');
    expect(componente.selecionada()).toBeNull();
    expect(pagina.querySelector('.resumo__sala')).toBeNull();
    expect(confirmar.disabled).toBe(true);
    expect([componente.data(), componente.horaInicio(), componente.duracao(), componente.pessoas(), componente.equipamentos()])
      .toEqual([data, hora, 45, 3, true]);

    sala.click();
    fixture.detectChanges();
    outra.click();
    fixture.detectChanges();
    expect(componente.selecionada()).toBe('Sala 03');
    expect(sala.getAttribute('aria-pressed')).toBe('false');
    expect(outra.getAttribute('aria-pressed')).toBe('true');
  });

  it('descarta a confirmação pendente no assistente quando o USER remove a sala', async () => {
    await entrarUsuarioComum(httpMock);
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    const componente = fixture.componentInstance;
    componente.selecionar('Sala 02');
    const conversa = componente.processarMensagemAssistente('Reservar Sala 02');
    httpMock.expectOne(`${environment.apiUrl}/api/agendamento/conversas`).flush({ conversaId: 7 });
    await aguardarMicrotarefas();
    httpMock.expectOne(`${environment.apiUrl}/api/agendamento/conversas/mensagens`).flush({
      conversaId: 7, estado: 'AGUARDANDO_CONFIRMACAO', mensagem: 'Confirmar?', sugestoes: [],
    });
    const confirmar = (await conversa).acoes!.find(acao => acao.rotulo === 'Confirmar agendamento')!;
    fixture.detectChanges();
    const sala = (fixture.nativeElement as HTMLElement)
      .querySelector<HTMLButtonElement>('button.sala[aria-pressed="true"]')!;
    sala.click();
    expect(componente.selecionada()).toBeNull();
    const resposta = await confirmar.aoClicar!() as RespostaAssistente;
    expect(resposta.texto).toContain('Escolha uma sala');
    httpMock.expectNone(`${environment.apiUrl}/api/agendamento/conversas/7/confirmar`);
  });

  it('mantém as oito regras fechadas quando o USER retorna ao agendamento na mesma aba', async () => {
    await entrarUsuarioComum(httpMock);
    const fixture = iniciar();
    const salas = [{ id: 2, nome: 'Sala 02' }];
    responder(salas);
    await fixture.whenStable();
    const pagina = fixture.nativeElement as HTMLElement;
    const aviso = pagina.querySelector<HTMLDialogElement>('dialog[open]')!;
    expect(aviso.querySelectorAll('li')).toHaveLength(8);
    expect(aviso.textContent).toContain('Não é permitido comer nas salas de reunião (exceto em eventos, com aviso prévio à equipe de Facilities).');
    fixture.componentInstance.selecionar('Sala 02');
    aviso.dispatchEvent(new Event('close'));
    fixture.detectChanges();
    expect(document.activeElement).toBe(pagina.querySelector('h1'));
    expect(fixture.componentInstance.selecionada()).toBe('Sala 02');
    fixture.componentInstance.atualizarPessoas(2);
    responder(salas);
    fixture.detectChanges();
    expect(pagina.querySelector('app-aviso-regras-salas')).toBeNull();
    fixture.destroy();

    const retorno = iniciar();
    responder([]);
    await retorno.whenStable();
    expect(retorno.nativeElement.querySelector('app-aviso-regras-salas')).toBeNull();
  });

  it('omite o aviso quando um ADMIN acessa a tela comum', () => {
    window.localStorage.setItem('fourscheduler.token', 'token-teste');
    window.localStorage.setItem('fourscheduler.perfil', 'ADMIN');
    const fixture = iniciar();
    responder([]);
    expect(fixture.nativeElement.querySelector('app-aviso-regras-salas')).toBeNull();
  });

  it.each([
    [1, 'Sala 01'],
    [2, 'Sala 02'],
    [3, 'Sala 03'],
  ])('should find room %i and keep five participants when selecting %s', (id, nome) => {
    const fixture = iniciar();
    responder([]);
    const componente = fixture.componentInstance;

    componente.atualizarPessoas(5);
    const busca = chamadaDeBusca();
    expect(busca.request.params.get('qntdPessoas')).toBe('5');
    busca.flush([{ id, nome, capacidade: 5, disponivel: true, localizacao: 'Tamboré' }]);
    componente.selecionar(nome);

    expect(componente.selecionada()).toBe(nome);
    expect(componente.salaEscolhida()?.capacidade).toBe(5);
    expect(componente.pessoas()).toBe(5);
    expect(componente.erroValidacao()).toBeNull();
    httpMock.expectNone((requisicao) => requisicao.url.includes('/api/salas/disponiveis'));
  });

  it.each([
    [15, '09:15'],
    [45, '09:45'],
    [75, '10:15'],
    [90, '10:30'],
    [105, '10:45'],
  ])('should search rooms for %i minutes in USER mode', (duracao, fim) => {
    const fixture = iniciar();
    responder([]);
    expect(fixture.componentInstance.duracoes).toEqual([15, 30, 45, 60, 75, 90, 105, 120]);

    fixture.componentInstance.atualizarDuracao(duracao);

    const chamada = chamadaDeBusca();
    expect(chamada.request.params.get('horaInicio')).toBe('09:00');
    expect(chamada.request.params.get('horaFim')).toBe(fim);
    chamada.flush([]);
    expect(fixture.componentInstance.erroValidacao()).toBeNull();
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
    const fixture = TestBed.createComponent(Agendamento);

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
  });

  it('should render the page title', async () => {
    const fixture = iniciar();
    responder([]);
    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('h1')?.textContent).toContain('Escolha uma sala');
  });

  it('should render the floating assistant', async () => {
    const fixture = iniciar();
    responder([]);
    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('app-assistente-ia .ai-assistant')).toBeTruthy();
  });

  it('should render one button per room', async () => {
    const fixture = iniciar();
    responder([{ id: 6, nome: 'Componivel 02' }]);
    await fixture.whenStable();
    fixture.detectChanges();

    const salas = (fixture.nativeElement as HTMLElement).querySelectorAll<HTMLButtonElement>(
      'button.sala',
    );
    // Só a Reunião Diretoria é restrita no fluxo comum; a Arena não é sala reservável.
    expect(salas.length).toBe(15);


    expect(Array.from(salas).filter((sala) => sala.getAttribute('aria-disabled') !== 'true').length)
      .toBe(1);
  });

  it('should show the empty state when no room is free', async () => {
    const fixture = iniciar();
    responder([]);
    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('app-vazio')).toBeTruthy();
  });

  it('should show the error state when the API fails', async () => {
    const fixture = iniciar();
    chamadaDeBusca().flush(
      { status: 500, message: 'Erro interno inesperado.' },
      { status: 500, statusText: 'Internal Server Error' },
    );
    await fixture.whenStable();
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('app-erro')).toBeTruthy();
  });

  it('should ask for login when confirming the reservation while unauthenticated', async () => {
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    await fixture.whenStable();

    fixture.componentInstance.selecionar('Sala 02');
    fixture.detectChanges();
    const botao = (fixture.nativeElement as HTMLElement)
      .querySelector<HTMLButtonElement>('.resumo__confirmar')!;
    expect(botao.disabled).toBe(false);
    botao.click();
    await fixture.whenStable();
    expect(TestBed.inject(ToastService).toasts()[0]).toMatchObject({
      tipo: 'erro',
      titulo: 'Token ausente ou inválido. Faça login novamente.',
    });
    expect(fixture.componentInstance.selecionada()).toBe('Sala 02');
    expect(httpMock.match(`${environment.apiUrl}/api/agendamento`).length).toBe(0);
  });

  it('exibe aviso vermelho quando a confirmação é rejeitada por token inválido', async () => {
    await entrarUsuarioComum(httpMock);
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    fixture.componentInstance.selecionar('Sala 02');
    const promessa = fixture.componentInstance.confirmarReserva();
    httpMock.expectOne(`${environment.apiUrl}/api/agendamento`).flush(
      { status: 401, message: 'Token ausente ou inválido. Faça login novamente.' },
      { status: 401, statusText: 'Unauthorized' },
    );
    await promessa;
    expect(TestBed.inject(ToastService).toasts()[0]).toMatchObject({
      tipo: 'erro',
      titulo: 'Token ausente ou inválido. Faça login novamente.',
    });
    expect(fixture.componentInstance.selecionada()).toBe('Sala 02');
  });

  it('exibe toast e alerta de conflito sem apagar a seleção nem os filtros', async () => {
    await entrarUsuarioComum(httpMock);
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    const componente = fixture.componentInstance;
    componente.selecionar('Sala 02');
    const filtros = [componente.data(), componente.horaInicio(), componente.duracao(), componente.pessoas()];
    const mensagem = 'Você já possui uma reserva nesse horário. Escolha outro horário para continuar.';
    const promessa = componente.confirmarReserva();
    httpMock.expectOne(`${environment.apiUrl}/api/agendamento`).flush(
      { status: 409, message: mensagem },
      { status: 409, statusText: 'Conflict' },
    );
    await promessa;
    fixture.detectChanges();

    expect(TestBed.inject(ToastService).toasts()[0]).toMatchObject({ tipo: 'erro', titulo: mensagem });
    expect(componente.erroConfirmacao()).toBe(mensagem);
    expect((fixture.nativeElement as HTMLElement).querySelector('[role="alert"]')?.textContent).toContain(mensagem);
    expect(componente.selecionada()).toBe('Sala 02');
    expect([componente.data(), componente.horaInicio(), componente.duracao(), componente.pessoas()]).toEqual(filtros);
    expect(componente.confirmando()).toBe(false);
  });

  it('exibe aviso vermelho quando a confirmação pelo assistente recebe 401', async () => {

    await entrarUsuarioComum(httpMock);
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    const conversa = fixture.componentInstance.processarMensagemAssistente('Reservar Sala 02');
    httpMock.expectOne(`${environment.apiUrl}/api/agendamento/conversas`).flush({ conversaId: 7 });
    await aguardarMicrotarefas();
    httpMock.expectOne(`${environment.apiUrl}/api/agendamento/conversas/mensagens`).flush({
      conversaId: 7, estado: 'AGUARDANDO_CONFIRMACAO', mensagem: 'Confirmar?', sugestoes: [],
    });
    const confirmar = (await conversa).acoes!.find(acao => acao.rotulo === 'Confirmar agendamento')!;
    const promessa = confirmar.aoClicar!() as Promise<RespostaAssistente>;
    httpMock.expectOne(`${environment.apiUrl}/api/agendamento/conversas/7/confirmar`).flush(
      { status: 401, message: 'Token ausente ou inválido. Faça login novamente.' },
      { status: 401, statusText: 'Unauthorized' },
    );
    expect((await promessa).texto).toContain('Faça login');
    expect(TestBed.inject(ToastService).toasts()[0]).toMatchObject({
      tipo: 'erro',
      titulo: 'Token ausente ou inválido. Faça login novamente.',
    });
  });

  it('should reject a weekend date update without searching availability', () => {
    const fixture = iniciar();
    responder([]);
    const componente = fixture.componentInstance;
    const dataInicial = componente.data();

    componente.atualizarData(proximaDataDeFimDeSemana(6));

    expect(componente.data()).toBe(dataInicial);
    expect(componente.erroValidacao()).toContain('segunda a sexta');
    expect(httpMock.match((requisicao) => requisicao.url.includes('/api/salas/disponiveis')))
      .toHaveLength(0);
  });

  it('should reject a restored weekend date before searching availability', () => {
    const fixture = iniciar();
    responder([]);
    const componente = fixture.componentInstance;
    componente.data.set(proximaDataDeFimDeSemana(0));
    componente.buscar();

    expect(componente.erroValidacao()).toContain('segunda a sexta');
    expect(httpMock.match(`${environment.apiUrl}/api/agendamento`)).toHaveLength(0);
    expect(httpMock.match((requisicao) => requisicao.url.includes('/api/salas/disponiveis')))
      .toHaveLength(0);
  });

  it('should search directory users and ignore an obsolete response', async () => {
    const fixture = iniciar();
    responder([]);
    const componente = fixture.componentInstance;

    componente.pesquisarParticipantes('Ana');
    await new Promise(resolve => setTimeout(resolve, 350));
    const antiga = httpMock.expectOne(req => req.url.includes('/api/agendamento/participantes'));
    expect(antiga.request.params.get('termo')).toBe('Ana');
    componente.pesquisarParticipantes('Bruno');
    antiga.flush([{ id: '1', nome: 'Ana', email: 'ana@teste.com' }]);
    await aguardarMicrotarefas();
    expect(componente.sugestoesParticipantes()).toEqual([]);

    await new Promise(resolve => setTimeout(resolve, 350));
    const atual = httpMock.expectOne(req => req.url.includes('/api/agendamento/participantes'));
    atual.flush([{ id: '2', nome: 'Bruno', email: 'bruno@teste.com' }]);
    await aguardarMicrotarefas();
    expect(componente.sugestoesParticipantes()).toHaveLength(1);
    componente.adicionarParticipante(componente.sugestoesParticipantes()[0]);
    componente.adicionarParticipante({ id: '2', nome: 'Bruno', email: 'BRUNO@teste.com' });
    expect(componente.participantes()).toHaveLength(1);
  });

  it('should create the reservation when authenticated and refresh the map', async () => {

    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    await fixture.whenStable();

    fixture.componentInstance.selecionar('Sala 02');
    fixture.componentInstance.tituloReuniao.set('Revisão de projeto');
    fixture.componentInstance.adicionarParticipante({ id: 'id-1', nome: 'Maria', email: 'maria@teste.com' });

    await entrarUsuarioComum(httpMock);

    const promessa = fixture.componentInstance.confirmarReserva();


    const chamada = httpMock.expectOne(`${environment.apiUrl}/api/agendamento`);
    expect(chamada.request.method).toBe('POST');
    expect(chamada.request.body).toMatchObject({
      salaId: [{ id: 2 }],
      qntdPessoas: 1,
      titulo: 'Revisão de projeto',
      participantes: ['maria@teste.com'],

    });

    chamada.flush({
      id: 'evento-exchange-1',
      sala: { id: 2, nome: 'Sala 02' },
      inicio: `${fixture.componentInstance.horaInicio()}:00`,

      fim: '15:00:00',
      status: 'CONFIRMADO',
      solicitante: { id: 3, nome: 'Usuario Teste Um', email: 'usuario@teste.com' },
      agendamentos: [{ id: 'evento-exchange-1', sala: { id: 2, nome: 'Sala 02' } }],

    });

    const texto = await promessa;
    expect(fixture.componentInstance.tituloReuniao()).toBe('');
    expect(fixture.componentInstance.participantes()).toEqual([]);
    expect(texto).toContain('Reserva confirmada para Sala 02');

    expect(texto).not.toContain('evento-exchange-1');

    const [ano, mes, dia] = fixture.componentInstance.data().split('-');
    expect(TestBed.inject(ToastService).toasts()[0]).toEqual({
      id: expect.any(Number),
      tipo: 'sucesso',
      titulo: `Reserva confirmada das 09:00 às 10:00 ${dia}/${mes}/${ano.slice(-2)}`,
    });
    expect(TestBed.inject(ToastService).toasts()[0].mensagem).toBeUndefined();

    responderOcupacoes();
    responder([]);
    await fixture.whenStable();
    expect(fixture.componentInstance.selecionada()).toBeNull();
  });

  it('should reset the date to today and the people count to 1 after confirming', async () => {
    const fixture = iniciar();
    responder([{ id: 6, nome: 'Componivel 02' }]);
    await fixture.whenStable();

    const componente = fixture.componentInstance;
    componente.data.set('2099-10-27');
    componente.pessoas.set(5);
    // Capacidade 8 do mapa: 5 pessoas não dispara a busca de ajuste da capacidade.
    componente.selecionar('Componivel 02');

    await entrarUsuarioComum(httpMock);

    const promessa = componente.confirmarReserva();

    const chamada = httpMock.expectOne(`${environment.apiUrl}/api/agendamento`);
    expect(chamada.request.body).toMatchObject({ data: '2099-10-27', qntdPessoas: 5 });

    chamada.flush({
      id: 'evento-exchange-2',
      sala: { id: 6, nome: 'Componivel 02' },

      inicio: '09:00:00',
      fim: '10:00:00',
      status: 'CONFIRMADO',
      solicitante: { id: 3, nome: 'Usuario Teste Um', email: 'usuario@teste.com' },
    });

    await promessa;
    // O aviso continua falando da reserva feita; o painel é que volta ao padrão.
    expect(TestBed.inject(ToastService).toasts()[0].titulo).toContain('27/10/99');
    expect(componente.data()).toBe(hojeIso());
    expect(componente.pessoas()).toBe(1);

    responderOcupacoes();
    responder([]);
    await fixture.whenStable();
  });

  it('should confirm using the selected room when the response has no room details', async () => {
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    await fixture.whenStable();

    fixture.componentInstance.selecionar('Sala 02');

    await entrarUsuarioComum(httpMock);

    const promessa = fixture.componentInstance.confirmarReserva();
    httpMock.expectOne(`${environment.apiUrl}/api/agendamento`).flush({
      id: 'evento-exchange-3',
      inicio: `${fixture.componentInstance.horaInicio()}:00`,

      fim: '15:00:00',
      status: 'CONFIRMADO',
      solicitante: null,
    });

    expect(await promessa).toContain('Reserva confirmada para Sala 02');

    responderOcupacoes();
    responder([]);
    await fixture.whenStable();
  });

  it('should ask for login in the assistant when unauthenticated', async () => {
    const fixture = iniciar();
    responder([]);
    await fixture.whenStable();

    const resposta =
      await fixture.componentInstance.processarMensagemAssistente('sala para 4 pessoas');

    expect(resposta.texto).toContain('Faça login');
    expect(httpMock.match(`${environment.apiUrl}/api/agendamento/conversas`).length).toBe(0);
  });

  it('should interpret, suggest rooms and confirm through the conversation', async () => {
    const fixture = iniciar();
    responder([{ id: 2, nome: 'Sala 02' }]);
    await fixture.whenStable();

    await entrarUsuarioComum(httpMock);

    // Data relativa: uma data fixa no passado faria a busca ser recusada.
    const amanha = new Date();
    amanha.setDate(amanha.getDate() + 1);
    const dataAmanha = paraIso(amanha);
    const [ano, mes, dia] = dataAmanha.split('-');

    const promessa =
      fixture.componentInstance.processarMensagemAssistente('sala para 4 pessoas amanhã às 14h');

    httpMock
      .expectOne(`${environment.apiUrl}/api/agendamento/conversas`)
      .flush({ conversaId: 7, status: 'RECEBENDO_SOLICITACAO' });
    await aguardarMicrotarefas();

    const chamadaMensagem = httpMock.expectOne(
      `${environment.apiUrl}/api/agendamento/conversas/mensagens`,
    );
    expect(chamadaMensagem.request.method).toBe('POST');
    expect(chamadaMensagem.request.body).toEqual({
      conversaId: 7,
      mensagem: 'sala para 4 pessoas amanhã às 14h',
    });
    chamadaMensagem.flush({
      conversaId: 7,
      estado: 'AGUARDANDO_ESCOLHA',
      mensagem: 'Encontrei algumas salas disponíveis. Qual você prefere?',
      sugestoes: [{ salaId: 2, nome: 'Sala 02', capacidade: 4, localizacao: 'Tamboré' }],
      data: dataAmanha,
      horaInicio: '14:00:00',
      horaFim: '15:00:00',
      qntdPessoas: 4,
    });
    await aguardarMicrotarefas();

    const resposta = await promessa;
    // A interpretação sincroniza o painel e recarrega o mapa.
    responderOcupacoes();
    responder([{ id: 2, nome: 'Sala 02' }]);

    expect(fixture.componentInstance.data()).toBe(dataAmanha);
    expect(fixture.componentInstance.horaInicio()).toBe('14:00');
    expect(fixture.componentInstance.duracao()).toBe(60);
    expect(fixture.componentInstance.pessoas()).toBe(4);

    const acaoSala = resposta.acoes?.find((item) => item.rotulo === 'Sala 02 · 4 pessoas');
    expect(acaoSala).toBeTruthy();

    const promessaSelecao = acaoSala?.aoClicar?.() as Promise<RespostaAssistente>;
    const chamadaSelecao = httpMock.expectOne(
      `${environment.apiUrl}/api/agendamento/conversas/7/selecionar`,
    );
    expect(chamadaSelecao.request.method).toBe('PATCH');
    expect(chamadaSelecao.request.body).toEqual({ salaId: 2 });
    chamadaSelecao.flush({
      conversaId: 7,
      estado: 'AGUARDANDO_CONFIRMACAO',
      mensagem: 'Você escolheu a sala Sala 02. Deseja confirmar o agendamento?',
      sugestoes: [],
      data: dataAmanha,
      horaInicio: '14:00:00',
      horaFim: '15:00:00',
      qntdPessoas: 4,
    });

    const respostaSelecao = await promessaSelecao;
    expect(fixture.componentInstance.selecionada()).toBe('Sala 02');

    const acaoConfirmar = respostaSelecao.acoes?.find(
      (item) => item.rotulo === 'Confirmar agendamento',
    );
    expect(acaoConfirmar?.primaria).toBe(true);

    const promessaConfirmacao = acaoConfirmar?.aoClicar?.() as Promise<RespostaAssistente>;
    httpMock
      .expectOne(`${environment.apiUrl}/api/agendamento/conversas/7/confirmar`)
      .flush({
        conversaId: 7,
        estado: 'CONFIRMADO',
        mensagem: 'Agendamento realizado com sucesso!',
        sugestoes: [],
        data: dataAmanha,
        horaInicio: '14:00:00',
        horaFim: '15:00:00',
        qntdPessoas: 4,
      });
    await aguardarMicrotarefas();

    // A confirmação recarrega o mapa com a sala já ocupada.
    responderOcupacoes();
    responder([]);
    const respostaConfirmacao = await promessaConfirmacao;

    expect(respostaConfirmacao.texto).toContain('sucesso');
    const toast = TestBed.inject(ToastService).toasts()[0];
    expect(toast.titulo).toBe(`Reserva confirmada das 14:00 às 15:00 ${dia}/${mes}/${ano.slice(-2)}`);
    expect(toast.mensagem).toBeUndefined();
    await fixture.whenStable();
  });

  it('should show a friendly message when the conversation backend fails', async () => {
    const fixture = iniciar();
    responder([]);
    await fixture.whenStable();

    await entrarUsuarioComum(httpMock);

    const promessa =
      fixture.componentInstance.processarMensagemAssistente('sala para 4 pessoas');

    httpMock
      .expectOne(`${environment.apiUrl}/api/agendamento/conversas`)
      .flush({ conversaId: 7, status: 'RECEBENDO_SOLICITACAO' });
    await aguardarMicrotarefas();

    httpMock
      .expectOne(`${environment.apiUrl}/api/agendamento/conversas/mensagens`)
      .flush(
        { status: 503, message: 'Não consegui interpretar o pedido agora.' },
        { status: 503, statusText: 'Service Unavailable' },
      );

    const resposta = await promessa;
    expect(resposta.texto).toContain('Não consegui interpretar o pedido agora.');
  });
});
