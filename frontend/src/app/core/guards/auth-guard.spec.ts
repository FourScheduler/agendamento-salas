import { TestBed } from '@angular/core/testing';
import { GuardResult, UrlTree } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';

import { authGuard } from './auth-guard';
import { AuthService } from '../services/auth.service';

describe('authGuard', () => {
  async function executar(): Promise<GuardResult> {
    let resultado: unknown;
    TestBed.runInInjectionContext(() => {
      resultado = authGuard({} as never, {} as never);
    });
    TestBed.inject(HttpTestingController)
      .expectOne(`${environment.apiUrl}/auth/config`)
      .flush({ mode: 'local' });
    return await (resultado as Promise<GuardResult>);
  }

  /** Prepara a sessão de teste e injeta um AuthService que lê o storage novo. */
  function comSessao(token?: string): void {
    window.localStorage.clear();
    if (token) {
      window.localStorage.setItem('fourscheduler.usuario', 'Ana');
      window.localStorage.setItem('fourscheduler.token', token);
    }

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    TestBed.inject(AuthService);
  }

  afterEach(() => {
    window.localStorage.clear();
  });

  it('should allow navigation when there is an active session', async () => {
    comSessao('token-valido');

    expect(await executar()).toBe(true);

    expect(TestBed.inject(AuthService).autenticado()).toBe(true);
  });

  it('should redirect to the portal when there is no session', async () => {
    comSessao();

    const destino = await executar();

    expect(destino).toBeInstanceOf(UrlTree);
    expect(String(destino)).toContain('/portal');
    expect(TestBed.inject(AuthService).autenticado()).toBe(false);
  });
});
