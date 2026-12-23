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
    expect(botao(raiz, 'Entrar com a Microsoft')).toBeTruthy();
    expect(botao(raiz, 'Entrar com e-mail e senha')).toBeTruthy();
    expect(raiz.textContent).toContain('Acesso permitido apenas para contas corporativas');
  });

  it('should only show a notice on the Microsoft button, with no HTTP request', async () => {
    const fixture = TestBed.createComponent(Login);
    await fixture.whenStable();
    const raiz = fixture.nativeElement as HTMLElement;

    botao(raiz, 'Entrar com a Microsoft')?.click();
    fixture.detectChanges();

    expect(raiz.querySelector('[role="status"]')?.textContent).toContain('ainda não está disponível');
    expect(TestBed.inject(AuthService).loginAberto()).toBe(false);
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
    expect((fixture.nativeElement as HTMLElement).querySelector('h1')?.textContent).toContain(
      'Agendamento de Salas',
    );
  });

});
