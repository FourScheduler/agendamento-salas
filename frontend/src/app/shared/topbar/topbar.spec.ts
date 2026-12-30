import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter, Router } from '@angular/router';
import { Topbar } from './topbar';
import { AuthService } from '../../core/services/auth.service';
import { apiErrorInterceptor } from '../../core/http/api-error';
import { authInterceptor } from '../../core/http/auth-interceptor';

@Component({ template: '' })
class RotaTeste {}

describe('Topbar', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    window.localStorage.clear();
    await TestBed.configureTestingModule({
      imports: [Topbar],
      providers: [
        provideRouter([
          { path: 'agendamento', component: RotaTeste },
          { path: 'agendamento-admin', component: RotaTeste },
          { path: 'minhas-reservas', component: RotaTeste },
          { path: 'login', component: RotaTeste },
        ]),
        provideHttpClient(withInterceptors([authInterceptor, apiErrorInterceptor])),
        provideHttpClientTesting(),
      ],
    }).compileComponents();
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
    window.localStorage.clear();
  });

  it('mostra o botão de entrada Microsoft sem formulário local', () => {
    const fixture = TestBed.createComponent(Topbar);
    fixture.detectChanges();
    const pagina = fixture.nativeElement as HTMLElement;
    expect(pagina.querySelector('.topbar__entrar')?.textContent).toContain('Microsoft');
    expect(pagina.querySelector('input[type="password"]')).toBeNull();
    expect(pagina.querySelector('.login-modal')).toBeNull();
    expect(pagina.querySelector('.topbar__usuario')).toBeNull();
  });

  it('leva à tela Microsoft ao clicar em Entrar', async () => {
    const fixture = TestBed.createComponent(Topbar);
    fixture.detectChanges();
    (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('.topbar__entrar')?.click();
    await fixture.whenStable();
    expect(TestBed.inject(Router).url).toBe('/login');
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('.login-modal')).toBeNull();
  });

  it('mantém Minhas reservas e o perfil à direita na sessão Microsoft', () => {
    window.localStorage.setItem('fourscheduler.token', 'token-microsoft');
    window.localStorage.setItem('fourscheduler.origem', 'microsoft');
    window.localStorage.setItem('fourscheduler.usuario', 'Usuária Microsoft');
    const fixture = TestBed.createComponent(Topbar);
    fixture.detectChanges();
    const pagina = fixture.nativeElement as HTMLElement;
    expect(pagina.querySelector('.topbar__reservas')?.textContent).toContain('Minhas reservas');
    const perfil = pagina.querySelector<HTMLButtonElement>('.topbar__usuario .topbar__avatar');
    expect(perfil).toBeTruthy();
    perfil!.click();
    fixture.detectChanges();
    expect(pagina.querySelector('.topbar__menu-perfil-sair')?.textContent).toBe('Sair');
  });

  it('mostra Tamboré no agendamento e nas reservas, mas esconde a barra no login', async () => {
    const fixture = TestBed.createComponent(Topbar);
    const router = TestBed.inject(Router);
    await router.navigateByUrl('/minhas-reservas');
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('.topbar__localizacao')?.textContent?.trim()).toBe('Tamboré');
    expect((fixture.nativeElement as HTMLElement).querySelector('.topbar__reservas')?.textContent).toContain('Minhas reservas');
    await router.navigateByUrl('/agendamento');
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('.topbar__localizacao')?.textContent?.trim()).toBe('Tamboré');
    await router.navigateByUrl('/login');
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('.topbar')).toBeNull();
  });

  it('fecha o menu ao clicar fora e encerra a sessão voltando ao login', async () => {
    const fixture = TestBed.createComponent(Topbar);
    const login = TestBed.inject(AuthService).concluirLoginMicrosoft();
    httpMock.expectOne('/api/auth/sso/sessao').flush('token-microsoft');
    await new Promise((resolve) => setTimeout(resolve, 0));
    httpMock.expectOne((req) => req.url.endsWith('/api/usuarios/me')).flush({ nome: 'Usuario Teste Um', perfilUsuario: 'USER' });
    await login;
    fixture.detectChanges();
    const pagina = fixture.nativeElement as HTMLElement;
    pagina.querySelector<HTMLButtonElement>('.topbar__avatar')?.click();
    fixture.detectChanges();
    expect(pagina.querySelector('.topbar__menu-perfil')?.textContent).toContain('Usuario Teste Um');
    document.body.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    fixture.detectChanges();
    expect(pagina.querySelector('.topbar__menu-perfil')).toBeNull();
    pagina.querySelector<HTMLButtonElement>('.topbar__avatar')?.click();
    fixture.detectChanges();
    pagina.querySelector<HTMLButtonElement>('.topbar__menu-perfil-sair')?.click();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(TestBed.inject(AuthService).autenticado()).toBe(false);
    expect(TestBed.inject(Router).url).toBe('/login');
    expect(pagina.querySelector('.topbar')).toBeNull();
  });
});
