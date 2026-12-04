import { TestBed } from '@angular/core/testing';
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter, UrlTree } from '@angular/router';
import { environment } from '../../../environments/environment';
import { AuthService } from './auth.service';
import { authInterceptor, pertenceAoBackend } from '../http/auth-interceptor';
import { apiErrorInterceptor } from '../http/api-error';
import { authGuard } from '../guards/auth-guard';
import { adminGuard } from '../guards/admin-guard';

const base = environment.apiUrl;
const usuario = {
  id: 9,
  nome: 'Ana Corporativa',
  email: 'ana@empresa.test',
  perfilUsuario: 'ADMIN',
};
const pausa = () => new Promise<void>((resolve) => setTimeout(resolve, 0));

describe('Autenticação BFF Entra', () => {
  let auth: AuthService;
  let http: HttpClient;
  let mock: HttpTestingController;

  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withInterceptors([authInterceptor, apiErrorInterceptor])),
        provideHttpClientTesting(),
      ],
    });
    auth = TestBed.inject(AuthService);
    http = TestBed.inject(HttpClient);
    mock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    mock.verify();
    localStorage.clear();
    sessionStorage.clear();
  });

  async function iniciar(perfil = usuario) {
    const inicializacao = auth.inicializar();
    mock.expectOne(`${base}/auth/config`).flush({ mode: 'entra' });
    await pausa();
    const me = mock.expectOne(`${base}/api/usuarios/me`);
    expect(me.request.withCredentials).toBe(true);
    expect(me.request.headers.has('Authorization')).toBe(false);
    me.flush(perfil);
    await inicializacao;
  }

  it('restaura o perfil no reload sem persistir credenciais ou perfil corporativo', async () => {
    await iniciar();
    expect(auth.autenticado()).toBe(true);
    expect(auth.usuario()).toBe('Ana Corporativa');
    expect(auth.ehAdmin()).toBe(true);
    expect(auth.token()).toBeNull();
    for (const chave of ['token', 'usuario', 'perfil']) {
      expect(localStorage.getItem(`fourscheduler.${chave}`)).toBeNull();
      expect(sessionStorage.getItem(`fourscheduler.${chave}`)).toBeNull();
    }
    await auth.entrar('ana@empresa.test', 'senha');
    mock.expectNone(`${base}/auth/login`);
  });

  it('aguarda config e perfil antes da decisão dos guards e compartilha o bootstrap', async () => {
    let decidiu = false;
    const primeiro = TestBed.runInInjectionContext(() =>
      authGuard({} as never, {} as never),
    ) as Promise<unknown>;
    const segundo = TestBed.runInInjectionContext(() =>
      adminGuard({} as never, {} as never),
    ) as Promise<unknown>;
    void primeiro.then(() => {
      decidiu = true;
    });
    mock.expectOne(`${base}/auth/config`).flush({ mode: 'entra' });
    await pausa();
    expect(decidiu).toBe(false);
    mock.expectOne(`${base}/api/usuarios/me`).flush(usuario);
    expect(await primeiro).toBe(true);
    expect(await segundo).toBe(true);
    await auth.inicializar();
    mock.expectNone(`${base}/auth/config`);
  });

  it('perfil USER corporativo não acessa a rota administrativa', async () => {
    await iniciar({ ...usuario, perfilUsuario: 'USER' });
    const resultado = await TestBed.runInInjectionContext(() =>
      adminGuard({} as never, {} as never),
    );
    expect(String(resultado)).toBe('/agendamento');
    expect(await TestBed.runInInjectionContext(() => authGuard({} as never, {} as never))).toBe(
      true,
    );
  });

  it('trata 401 no bootstrap como visitante, sem erro ou redirecionamento de login', async () => {
    const guard = TestBed.runInInjectionContext(() =>
      authGuard({} as never, {} as never),
    ) as Promise<unknown>;
    mock.expectOne(`${base}/auth/config`).flush({ mode: 'entra' });
    await pausa();
    mock
      .expectOne(`${base}/api/usuarios/me`)
      .flush(null, { status: 401, statusText: 'Unauthorized' });
    expect(await guard).toBeInstanceOf(UrlTree);
    expect(auth.autenticado()).toBe(false);
    expect(auth.erroInicializacao()).toBeNull();
    mock.expectNone(`${base}/auth/logout`);
  });

  it('não permite que storage local antigo autentique o modo corporativo', async () => {
    localStorage.setItem('fourscheduler.token', 'jwt-antigo');
    localStorage.setItem('fourscheduler.perfil', 'ADMIN');
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor, apiErrorInterceptor])),
        provideHttpClientTesting(),
      ],
    });
    auth = TestBed.inject(AuthService);
    mock = TestBed.inject(HttpTestingController);
    expect(auth.token()).toBe('jwt-antigo');
    const inicio = auth.inicializar();
    mock.expectOne(`${base}/auth/config`).flush({ mode: 'entra' });
    await pausa();
    const me = mock.expectOne(`${base}/api/usuarios/me`);
    expect(me.request.headers.has('Authorization')).toBe(false);
    me.flush(null, { status: 401, statusText: 'Unauthorized' });
    await inicio;
    expect(auth.autenticado()).toBe(false);
    expect(localStorage.getItem('fourscheduler.token')).toBeNull();
    expect(auth.ehAdmin()).toBe(false);
  });

  it.each([401, 503])(
    'falha %s de configuração não habilita login local por fallback',
    async (status) => {
      const inicio = auth.inicializar();
      mock.expectOne(`${base}/auth/config`).flush(null, { status, statusText: 'Unavailable' });

      await inicio;
      expect(auth.erroInicializacao()).toBeTruthy();
      expect(auth.autenticado()).toBe(false);
      await auth.entrar('ana@empresa.test', 'senha');
      mock.expectNone(`${base}/auth/login`);
    },
  );

  it('preserva login local quando a configuração é local', async () => {
    const inicio = auth.inicializar();
    mock.expectOne(`${base}/auth/config`).flush({ mode: 'local' });
    await inicio;
    mock.expectNone(`${base}/api/usuarios/me`);
    const login = auth.entrar('ana@empresa.test', 'senha');
    const pedido = mock.expectOne(`${base}/auth/login`);
    expect(pedido.request.body).toEqual({ email: 'ana@empresa.test', password: 'senha' });
    pedido.flush('jwt-local');
    await pausa();
    const me = mock.expectOne(`${base}/api/usuarios/me`);
    expect(me.request.headers.get('Authorization')).toBe('Bearer jwt-local');
    me.flush(usuario);
    await login;
    expect(auth.autenticado()).toBe(true);
    expect(localStorage.getItem('fourscheduler.token')).toBe('jwt-local');
  });

  it('carrega CSRF uma vez antes de mutações concorrentes e envia cookie e header', async () => {
    await iniciar();
    for (const metodo of ['POST', 'PUT', 'PATCH', 'DELETE']) {
      http.request(metodo, `${base}/api/teste/${metodo}`, { body: {} }).subscribe();
    }
    mock.expectNone(`${base}/api/teste/POST`);
    const csrf = mock.expectOne(`${base}/auth/csrf`);
    expect(csrf.request.withCredentials).toBe(true);
    csrf.flush({ token: 'csrf-spring', headerName: 'X-XSRF-TOKEN' });
    await pausa();
    for (const metodo of ['POST', 'PUT', 'PATCH', 'DELETE']) {
      const pedido = mock.expectOne(`${base}/api/teste/${metodo}`);
      expect(pedido.request.withCredentials).toBe(true);
      expect(pedido.request.headers.get('X-XSRF-TOKEN')).toBe('csrf-spring');
      expect(pedido.request.headers.has('Authorization')).toBe(false);
      pedido.flush({});
    }
  });

  it('não envia mutação se a consulta CSRF falhar e permite nova tentativa', async () => {
    await iniciar();
    let falhou = false;
    http.post(`${base}/api/teste`, {}).subscribe({
      error: () => {
        falhou = true;
      },
    });
    mock.expectOne(`${base}/auth/csrf`).flush(null, { status: 503, statusText: 'Unavailable' });
    await pausa();
    expect(falhou).toBe(true);
    mock.expectNone(`${base}/api/teste`);
    http.post(`${base}/api/teste`, {}).subscribe();
    mock.expectOne(`${base}/auth/csrf`).flush({ token: 'novo', headerName: 'X-XSRF-TOKEN' });
    await pausa();
    mock.expectOne(`${base}/api/teste`).flush({});
  });

  it('GET não carrega CSRF e 401 limpa estado sem refresh, retry ou logout', async () => {
    await iniciar();
    let status = 0;
    http.get(`${base}/api/teste`).subscribe({
      error: (erro) => {
        status = erro.status;
      },
    });
    mock.expectOne(`${base}/api/teste`).flush(null, { status: 401, statusText: 'Unauthorized' });
    expect(status).toBe(401);
    expect(auth.autenticado()).toBe(false);
    expect(auth.usuario()).toBeNull();
    expect(auth.perfil()).toBeNull();
    mock.expectNone(`${base}/auth/csrf`);
    mock.expectNone(`${base}/auth/logout`);
    await auth.inicializar();
    mock.expectNone(`${base}/auth/config`);
  });

  it('logout espera CSRF e 204 antes de limpar a sessão', async () => {
    await iniciar();
    const saida = auth.sair();
    expect(auth.autenticado()).toBe(true);
    mock.expectOne(`${base}/auth/csrf`).flush({ token: 'csrf-logout', headerName: 'X-XSRF-TOKEN' });
    await pausa();
    const logout = mock.expectOne(`${base}/auth/logout`);
    expect(logout.request.method).toBe('POST');
    expect(logout.request.withCredentials).toBe(true);
    expect(logout.request.headers.get('X-XSRF-TOKEN')).toBe('csrf-logout');
    expect(auth.autenticado()).toBe(true);
    logout.flush(null, { status: 204, statusText: 'No Content' });
    await saida;
    expect(auth.autenticado()).toBe(false);
  });

  it('falha de logout mantém sessão e permite tentar novamente', async () => {
    await iniciar();
    const saida = auth.sair();
    const resultado = expect(saida).rejects.toMatchObject({ status: 503 });
    mock.expectOne(`${base}/auth/csrf`).flush({ token: 'csrf', headerName: 'X-XSRF-TOKEN' });
    await pausa();
    mock.expectOne(`${base}/auth/logout`).flush(null, { status: 503, statusText: 'Unavailable' });
    await resultado;
    expect(auth.autenticado()).toBe(true);
  });

  it('não envia cookies, Bearer ou CSRF para serviços externos e origens parecidas', async () => {
    await iniciar();
    for (const destino of [
      'https://externo.test/api/teste',
      `${base.replace('localhost', 'localhost.malicioso.test')}/api/teste`,
      '/assets/logo.png',
    ]) {
      http.post(destino, {}).subscribe();
      const pedido = mock.expectOne(destino);
      expect(pedido.request.withCredentials).toBe(false);
      expect(pedido.request.headers.has('Authorization')).toBe(false);
      expect(pedido.request.headers.has('X-XSRF-TOKEN')).toBe(false);
      pedido.flush({});
    }
    expect(pertenceAoBackend(`${base}/api/teste`)).toBe(true);
    mock.expectNone(`${base}/auth/csrf`);
  });
});
