import { Component } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { Login } from './login';
import { AuthService } from '../../core/services/auth.service';

@Component({ template: '' })
class RotaTeste {}

describe('Login', () => {
  beforeEach(async () => {
    window.localStorage.clear();
    await TestBed.configureTestingModule({
      imports: [Login],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([
          { path: '', pathMatch: 'full', component: RotaTeste },
          { path: 'agendamento', component: RotaTeste },

          { path: 'agendamento-admin', component: RotaTeste },
        ]),
      ],
    }).compileComponents();
  });

  afterEach(() => {
    window.localStorage.clear();
  });

  function autenticarComo(perfil: 'USER' | 'ADMIN'): void {
    window.localStorage.setItem('fourscheduler.usuario', 'Usuario Teste');
    window.localStorage.setItem('fourscheduler.token', 'token-jwt-123');
    window.localStorage.setItem('fourscheduler.perfil', perfil);
  }

  function botao(raiz: HTMLElement, texto: string): HTMLButtonElement | undefined {
    return Array.from(raiz.querySelectorAll<HTMLButtonElement>('button')).find((item) =>
      item.textContent?.includes(texto),
    );
  }

  it('should render the title, both buttons and the corporate note', async () => {
    const fixture = TestBed.createComponent(Login);
    await fixture.whenStable();

    const raiz = fixture.nativeElement as HTMLElement;
    expect(raiz.querySelector('h1')?.textContent).toContain('Agendamento de Salas');
    expect(microsoft(raiz)).toBeTruthy();

    expect(botao(raiz, 'Entrar com e-mail e senha')).toBeTruthy();
    expect(raiz.textContent).toContain('Acesso permitido apenas para contas corporativas');
  });

  function microsoft(raiz: HTMLElement): HTMLAnchorElement | null {
    return raiz.querySelector<HTMLAnchorElement>('a.login__microsoft');
  }

  /** Espera a cadeia assíncrona (HTTP + navegação) até a condição valer. */
  async function aguardar(condicao: () => boolean): Promise<void> {
    for (let tentativa = 0; tentativa < 50 && !condicao(); tentativa++) {
      await new Promise((resolver) => setTimeout(resolver, 10));
    }
  }

  async function abrirComRetorno(status: string) {

    await TestBed.inject(Router).navigateByUrl(`/?microsoft=${status}`);
    const fixture = TestBed.createComponent(Login);
    await fixture.whenStable();
    return fixture;
  }

  it('should start the Microsoft flow through the backend on the same host', async () => {
    const fixture = TestBed.createComponent(Login);
    await fixture.whenStable();

    const link = microsoft(fixture.nativeElement as HTMLElement);
    expect(link?.getAttribute('href')).toBe('/oauth2/authorization/entra');
    TestBed.inject(HttpTestingController).verify();
  });

  it.each([
    { perfilUsuario: 'ADMIN', destino: '/agendamento-admin' },
    { perfilUsuario: 'USER', destino: '/agendamento' },
  ])('should open $destino after Microsoft login with profile $perfilUsuario', async ({ perfilUsuario, destino }) => {
    const fixture = await abrirComRetorno('sucesso');
    const http = TestBed.inject(HttpTestingController);

    const troca = http.expectOne('/api/auth/sso/sessao');
    expect(troca.request.method).toBe('POST');
    expect(troca.request.withCredentials).toBe(true);
    troca.flush('token-microsoft');

    // O perfil é pedido depois que o token é guardado.
    const auth = TestBed.inject(AuthService);
    await aguardar(() => auth.token() !== null);
    const perfil = http.expectOne((req) => req.url.endsWith('/api/usuarios/me'));
    perfil.flush({ nome: 'Lucas', perfilUsuario });
    await aguardar(() => !fixture.componentInstance.conectandoMicrosoft());
    fixture.detectChanges();


    expect(auth.token()).toBe('token-microsoft');
    expect(auth.usuario()).toBe('Lucas');
    expect(auth.ehAdmin()).toBe(perfilUsuario === 'ADMIN');
    expect(TestBed.inject(Router).url).toBe(destino);
  });

  it('should explain when Microsoft access is forbidden', async () => {

    const fixture = await abrirComRetorno('sucesso');
    TestBed.inject(HttpTestingController)
      .expectOne('/api/auth/sso/sessao')
      .flush('', { status: 403, statusText: 'Forbidden' });
    await aguardar(() => !fixture.componentInstance.conectandoMicrosoft());
    fixture.detectChanges();


    const raiz = fixture.nativeElement as HTMLElement;
    expect(raiz.querySelector('[role="status"]')?.textContent).toContain('não foi autorizado');

    expect(TestBed.inject(AuthService).autenticado()).toBe(false);
  });

  it('should show a notice when the Microsoft login was cancelled, with no HTTP request', async () => {
    const fixture = await abrirComRetorno('cancelado');
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).querySelector('[role="status"]')?.textContent)
      .toContain('cancelado');
    TestBed.inject(HttpTestingController).verify();
  });


  it('should open the e-mail and password modal for the booking screen', async () => {
    const fixture = TestBed.createComponent(Login);
    await fixture.whenStable();

    botao(fixture.nativeElement as HTMLElement, 'Entrar com e-mail e senha')?.click();

    const auth = TestBed.inject(AuthService);
    expect(auth.loginAberto()).toBe(true);
    expect(auth.destinoLogin()).toBe('agendamento');
  });

  it('should stay on the login screen even when a session is already saved', async () => {
    autenticarComo('USER');

    const fixture = TestBed.createComponent(Login);
    await fixture.whenStable();

    expect(TestBed.inject(Router).url).toBe('/');
    expect(microsoft(fixture.nativeElement as HTMLElement)).toBeTruthy();

    expect((fixture.nativeElement as HTMLElement).querySelector('h1')?.textContent).toContain(
      'Agendamento de Salas',
    );
  });

});
