import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { Component } from '@angular/core';


import { firstValueFrom } from 'rxjs';
import { AuthService } from '../services/auth.service';
import { apiErrorInterceptor } from './api-error';

@Component({ template: '' })
class RotaLoginTeste {}

describe('apiErrorInterceptor', () => {

  let http: HttpClient;
  let httpMock: HttpTestingController;
  let auth: AuthService;

  beforeEach(() => {
    localStorage.clear();
    localStorage.setItem('fourscheduler.token', 'token-vencido');
    localStorage.setItem('fourscheduler.usuario', 'Maria');
    TestBed.configureTestingModule({
      providers: [provideRouter([{ path: 'login', component: RotaLoginTeste }])
, provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting()],

    });
    http = TestBed.inject(HttpClient);
    httpMock = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.clear();
  });

  it('encerra a sessão e abre o login quando a API recusa o token (401)', async () => {
    const chamada = firstValueFrom(http.get('/api/salas/disponiveis'));
    httpMock
      .expectOne('/api/salas/disponiveis')
      .flush({ status: 401, message: 'Token ausente ou inválido.' }, { status: 401, statusText: 'Unauthorized' });

    await expect(chamada).rejects.toEqual({ status: 401, message: 'Token ausente ou inválido.' });
    expect(auth.autenticado()).toBe(false);
    expect(localStorage.getItem('fourscheduler.token')).toBeNull();
    await vi.waitFor(() => expect(TestBed.inject(Router).url).toBe('/login'));


  });

  it('não encerra a sessão quando o 401 vem da troca SSO', async () => {
    const chamada = firstValueFrom(http.post('/api/auth/sso/sessao', {}));
    httpMock
      .expectOne('/api/auth/sso/sessao')
      .flush({ status: 401, message: 'Troca SSO recusada.' }, { status: 401, statusText: 'Unauthorized' });

    await expect(chamada).rejects.toEqual({ status: 401, message: 'Troca SSO recusada.' });
    expect(auth.autenticado()).toBe(true);
  });


  it('mantém a sessão em erros que não são 401', async () => {
    const chamada = firstValueFrom(http.get('/api/usuarios'));
    httpMock
      .expectOne('/api/usuarios')
      .flush({ status: 403, message: 'Sem permissão.' }, { status: 403, statusText: 'Forbidden' });

    await expect(chamada).rejects.toEqual({ status: 403, message: 'Sem permissão.' });
    expect(auth.autenticado()).toBe(true);
  });
});
