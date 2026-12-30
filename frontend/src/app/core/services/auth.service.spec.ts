import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { AuthService } from './auth.service';
import { provideRouter, Router } from '@angular/router';
import { Component } from '@angular/core';

import { environment } from '../../../environments/environment';


@Component({ template: '' })
class RotaLoginTeste {}

function aguardarMicrotarefas(): Promise<void> {

  return new Promise((resolve) => setTimeout(resolve, 0));
}

/** Responde a troca da sessão Microsoft pelo token da aplicação. */
function responderLogin(httpMock: HttpTestingController, token = 'token-jwt-123') {
  const chamada = httpMock.expectOne('/api/auth/sso/sessao');
  expect(chamada.request.method).toBe('POST');
  expect(chamada.request.withCredentials).toBe(true);
  chamada.flush(token);
}


/** Responde o GET /api/usuarios/me com o perfil informado. */
function responderPerfil(
  httpMock: HttpTestingController,
  perfil: Record<string, unknown> = {
    id: 3,
    nome: 'Usuario Teste Um',
    email: 'usuario@teste.com',
    perfilUsuario: 'USER',
  },
) {
  httpMock.expectOne(`${environment.apiUrl}/api/usuarios/me`).flush(perfil);
}

describe('AuthService', () => {
  let service: AuthService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    window.localStorage.clear();
    window.sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideRouter([{ path: 'login', component: RotaLoginTeste }])
, provideHttpClient(), provideHttpClientTesting()],

    });
    service = TestBed.inject(AuthService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
    window.localStorage.clear();
    window.sessionStorage.clear();
  });

  function recarregarAplicacao(): AuthService {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({ providers: [provideRouter([{ path: 'login', component: RotaLoginTeste }])
, provideHttpClient(), provideHttpClientTesting()] });

    return TestBed.inject(AuthService);
  }

  it('restaura a dispensa no F5 e volta a mostrar as regras em outra aba independente', () => {
    // Uma sessão anterior à criação do aviso também pode dispensá-lo.
    window.localStorage.setItem('fourscheduler.token', 'token-existente');
    window.localStorage.setItem('fourscheduler.perfil', 'USER');
    const primeiraEntrada = recarregarAplicacao();
    expect(primeiraEntrada.exibirAvisoRegras()).toBe(true);
    primeiraEntrada.fecharAvisoRegras();
    expect(recarregarAplicacao().exibirAvisoRegras()).toBe(false);

    window.sessionStorage.clear();
    expect(recarregarAplicacao().exibirAvisoRegras()).toBe(true);
  });

  it('volta a mostrar as regras após logout e novo login Microsoft', async () => {
    async function entrar() {
      const login = service.concluirLoginMicrosoft();
      responderLogin(httpMock);
      await aguardarMicrotarefas();
      responderPerfil(httpMock, { nome: 'Mesmo nome', perfilUsuario: 'USER' });
      await login;
    }

    await entrar();
    service.fecharAvisoRegras();
    expect(service.exibirAvisoRegras()).toBe(false);
    const marcadorAntigo = window.sessionStorage.getItem('fourscheduler.avisoRegrasFechado')!;
    service.sair();
    expect(window.sessionStorage.getItem('fourscheduler.avisoRegrasFechado')).toBeNull();
    await entrar();
    expect(service.exibirAvisoRegras()).toBe(true);

    // Uma aba antiga ainda pode ter o marcador do login anterior ao recarregar.
    window.sessionStorage.setItem('fourscheduler.avisoRegrasFechado', marcadorAntigo);
    expect(recarregarAplicacao().exibirAvisoRegras()).toBe(true);
  });


  it('should start unauthenticated when there is no saved session', () => {
    expect(service.autenticado()).toBe(false);
    expect(service.usuario()).toBeNull();
    expect(service.token()).toBeNull();
    expect(service.perfil()).toBeNull();
    expect(service.ehAdmin()).toBe(false);
  });

  it('autentica com Microsoft e persiste a sessão', async () => {
    const promessa = service.concluirLoginMicrosoft();
    responderLogin(httpMock);


    await aguardarMicrotarefas();
    responderPerfil(httpMock, {
      id: 3,
      nome: 'Usuario Teste Um',
      email: 'usuario@teste.com',
      perfilUsuario: 'USER',
    });

    await promessa;

    expect(service.autenticado()).toBe(true);
    expect(service.microsoft()).toBe(true);
    expect(service.usuario()).toBe('Usuario Teste Um');
    expect(service.token()).toBe('token-jwt-123');

    expect(service.perfil()).toBe('USER');
    expect(window.localStorage.getItem('fourscheduler.usuario')).toBe('Usuario Teste Um');
    expect(window.localStorage.getItem('fourscheduler.token')).toBe('token-jwt-123');
  });

  it('should store the ADMIN profile after a successful login', async () => {
    const promessa = service.concluirLoginMicrosoft();


    responderLogin(httpMock, 'token-admin');
    await aguardarMicrotarefas();
    responderPerfil(httpMock, {
      id: 1,
      nome: 'Administrador Principal',
      email: 'admin@teste.com',
      perfilUsuario: 'ADMIN',
    });

    await promessa;

    expect(service.usuario()).toBe('Administrador Principal');
    expect(service.perfil()).toBe('ADMIN');
    expect(service.ehAdmin()).toBe(true);
    expect(window.localStorage.getItem('fourscheduler.perfil')).toBe('ADMIN');
  });

  it('usa nome alternativo sem privilégio de admin quando o perfil não carrega', async () => {
    const promessa = service.concluirLoginMicrosoft();


    responderLogin(httpMock);
    await aguardarMicrotarefas();
    httpMock.expectOne(`${environment.apiUrl}/api/usuarios/me`).flush('erro', {
      status: 500,
      statusText: 'Internal Server Error',
    });

    await promessa;

    expect(service.autenticado()).toBe(true);
    expect(service.usuario()).toBe('Usuário Microsoft');

    // Sem perfil vindo do backend, a sessão não pode se passar por admin.
    expect(service.ehAdmin()).toBe(false);
    expect(service.token()).toBe('token-jwt-123');
  });

  it('should default to the USER profile when the backend does not send one', async () => {
    const promessa = service.concluirLoginMicrosoft();


    responderLogin(httpMock, 'token-jwt');
    await aguardarMicrotarefas();
    httpMock.expectOne(`${environment.apiUrl}/api/usuarios/me`).flush({
      id: 3,
      nome: 'Usuario Teste Um',
      email: 'usuario@teste.com',
    });

    await promessa;

    expect(service.perfil()).toBe('USER');
    expect(service.ehAdmin()).toBe(false);
  });

  it('não cria sessão quando a troca Microsoft é recusada', async () => {
    const promessa = service.concluirLoginMicrosoft();
    httpMock.expectOne('/api/auth/sso/sessao').flush('', { status: 403, statusText: 'Forbidden' });
    await expect(promessa).rejects.toThrow();
    expect(service.autenticado()).toBe(false);
    expect(window.localStorage.getItem('fourscheduler.token')).toBeNull();
  });


  it('should sign out and clear storage', async () => {
    const promessa = service.concluirLoginMicrosoft();

    responderLogin(httpMock);
    await aguardarMicrotarefas();
    responderPerfil(httpMock);
    await promessa;

    service.sair();

    expect(service.autenticado()).toBe(false);
    expect(service.perfil()).toBeNull();
    expect(window.localStorage.getItem('fourscheduler.usuario')).toBeNull();
    expect(window.localStorage.getItem('fourscheduler.token')).toBeNull();
    expect(window.localStorage.getItem('fourscheduler.perfil')).toBeNull();
  });

  it('should restore the saved session from storage', () => {
    window.localStorage.setItem('fourscheduler.usuario', 'Ana');
    window.localStorage.setItem('fourscheduler.token', 'token-antigo');
    window.localStorage.setItem('fourscheduler.perfil', 'ADMIN');

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [provideRouter([{ path: 'login', component: RotaLoginTeste }]), provideHttpClient(), provideHttpClientTesting()],

    });
    const novaSessao = TestBed.inject(AuthService);

    expect(novaSessao.usuario()).toBe('Ana');
    expect(novaSessao.token()).toBe('token-antigo');
    expect(novaSessao.autenticado()).toBe(true);
    expect(novaSessao.ehAdmin()).toBe(true);
  });

  it('encerra automaticamente a sessão no vencimento sem chamar a API', async () => {
    vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'] });
    try {
      const exp = Math.floor(Date.now() / 1000) + 60;
      const token = `cabecalho.${btoa(JSON.stringify({ exp }))}.assinatura`;
      const login = service.concluirLoginMicrosoft();

      responderLogin(httpMock, token);
      await Promise.resolve();
      responderPerfil(httpMock);
      await login;

      vi.advanceTimersByTime(59_000);
      expect(service.autenticado()).toBe(true);
      vi.advanceTimersByTime(1_000);
      expect(service.autenticado()).toBe(false);
      await vi.waitFor(() => expect(TestBed.inject(Router).url).toBe('/login'));



      expect(localStorage.getItem('fourscheduler.token')).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it('encerra uma sessão já vencida ao recarregar a aplicação', async () => {

    const token = `cabecalho.${btoa(JSON.stringify({ exp: Math.floor(Date.now() / 1000) - 1 }))}.assinatura`;
    localStorage.setItem('fourscheduler.token', token);
    const novaSessao = recarregarAplicacao();

    expect(novaSessao.autenticado()).toBe(false);
    await aguardarMicrotarefas();
    expect(TestBed.inject(Router).url).toBe('/login');


    expect(localStorage.getItem('fourscheduler.token')).toBeNull();
  });

  it('reconfere o prazo quando a aba volta a receber foco', async () => {

    vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'] });
    try {
      const token = `cabecalho.${btoa(JSON.stringify({ exp: Math.floor(Date.now() / 1000) + 60 }))}.assinatura`;
      localStorage.setItem('fourscheduler.token', token);
      const novaSessao = recarregarAplicacao();
      vi.setSystemTime(Date.now() + 61_000); // Simula um timer atrasado pelo navegador.
      window.dispatchEvent(new Event('focus'));
      expect(novaSessao.autenticado()).toBe(false);
      await vi.waitFor(() => expect(TestBed.inject(Router).url).toBe('/login'));


    } finally {
      vi.useRealTimers();
    }
  });

  it('should ignore a corrupted saved profile', () => {

    window.localStorage.setItem('fourscheduler.usuario', 'Ana');
    window.localStorage.setItem('fourscheduler.token', 'token-antigo');
    window.localStorage.setItem('fourscheduler.perfil', 'QUALQUER');

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [provideRouter([{ path: 'login', component: RotaLoginTeste }]), provideHttpClient(), provideHttpClientTesting()],

    });
    const novaSessao = TestBed.inject(AuthService);

    expect(novaSessao.perfil()).toBeNull();
    expect(novaSessao.ehAdmin()).toBe(false);
  });
});
