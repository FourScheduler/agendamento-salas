import { Injectable, computed, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { environment } from '../../../environments/environment';
import { LoginRequest, PerfilUsuario, Usuario } from '../models/api.models';
import { CsrfService } from './csrf.service';
import { erroDeAutenticacao } from '../http/api-error';

const CHAVE_USUARIO = 'fourscheduler.usuario';
const CHAVE_TOKEN = 'fourscheduler.token';
const CHAVE_PERFIL = 'fourscheduler.perfil';
const CHAVE_SESSAO = 'fourscheduler.sessao';
const CHAVE_AVISO = 'fourscheduler.avisoRegrasFechado';

/** Login local com JWT ou sessão corporativa HttpOnly administrada pelo BFF. */

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(CsrfService);
  private inicializacao?: Promise<void>;
  readonly modo = signal<'local' | 'entra'>('local');
  readonly erroInicializacao = signal<string | null>(null);
  private readonly sessaoCorporativa = signal(false);

  /** Executado pelo initializer antes da primeira navegação, inclusive no reload. */
  inicializar(): Promise<void> {
    return (this.inicializacao ??= this.carregarConfiguracao());
  }

  private async carregarConfiguracao(): Promise<void> {
    let configuracaoCarregada = false;
    try {
      const config = await firstValueFrom(
        this.http.get<{ mode: 'local' | 'entra' }>(`${environment.apiUrl}/auth/config`),
      );
      if (config.mode !== 'local' && config.mode !== 'entra') {
        throw new Error('Modo de autenticação inválido.');
      }
      configuracaoCarregada = true;
      this.modo.set(config.mode);

      if (config.mode === 'entra') {
        this.tokenInterno.set(null);
        this.usuarioInterno.set(null);
        this.perfilInterno.set(null);
        salvarValor(CHAVE_TOKEN, null);
        salvarValor(CHAVE_USUARIO, null);
        salvarValor(CHAVE_PERFIL, null);

        const perfil = await firstValueFrom(
          this.http.get<Usuario>(`${environment.apiUrl}/api/usuarios/me`, {
            withCredentials: true,
          }),
        );
        this.usuarioInterno.set(perfil.nome?.trim() || perfil.email);
        this.perfilInterno.set(perfil.perfilUsuario);
        this.sessaoCorporativa.set(true);
        // Marcador não sensível, distinto de qualquer credencial OIDC.
        this.idSessao = lerValor(CHAVE_SESSAO) ?? novaSessao();
      }
    } catch (erro: unknown) {
      this.limparSessao();
      if (!configuracaoCarregada || !erroDeAutenticacao(erro)) {
        this.erroInicializacao.set(
          'Não foi possível carregar a autenticação. Recarregue a página para tentar novamente.',
        );
      }
    }
  }

  entrarComMicrosoft(): void {
    if (this.modo() === 'entra' && !this.erroInicializacao()) {
      window.location.assign(`${environment.apiUrl}/oauth2/authorization/entra`);
    }
  }

  private readonly usuarioInterno = signal<string | null>(lerValor(CHAVE_USUARIO));
  private readonly tokenInterno = signal<string | null>(lerValor(CHAVE_TOKEN));
  private readonly perfilInterno = signal<PerfilUsuario | null>(lerPerfil(CHAVE_PERFIL));
  // Sessões já abertas antes desta versão recebem um identificador na primeira leitura.
  private idSessao = this.tokenInterno() ? (lerValor(CHAVE_SESSAO) ?? novaSessao()) : null;
  private readonly sessaoDoAvisoFechado = signal(lerValor(CHAVE_AVISO, 'sessionStorage'));

  readonly usuario = this.usuarioInterno.asReadonly();
  readonly token = this.tokenInterno.asReadonly();
  readonly perfil = this.perfilInterno.asReadonly();
  readonly autenticado = computed(() =>
    this.modo() === 'entra' ? this.sessaoCorporativa() : this.tokenInterno() !== null,
  );

  readonly ehAdmin = computed(() => this.perfilInterno() === 'ADMIN');
  readonly exibirAvisoRegras = computed(
    () =>
      this.autenticado() &&
      this.perfil() === 'USER' &&
      this.sessaoDoAvisoFechado() !== this.idSessao,
  );

  fecharAvisoRegras(): void {
    this.registrarAvisoFechado(this.idSessao);
  }

  private registrarAvisoFechado(sessao: string | null): void {
    this.sessaoDoAvisoFechado.set(sessao);
    salvarValor(CHAVE_AVISO, sessao, 'sessionStorage');
  }

  /** Modal de login aberto, seja pela topbar ou pelo portal sem sessão. */
  readonly loginAberto = signal(false);
  /**
   * Destino pretendido quando o login foi aberto por um acesso do portal
   * ('agendamento'); nulo quando o usuário clicou apenas em Entrar e deve
   * permanecer na página após autenticar.
   */
  readonly destinoLogin = signal<'agendamento' | null>(null);

  /** Abre o modal de login; um destino direciona a tela do perfil após entrar. */
  abrirLogin(destino: 'agendamento' | null = null): void {
    this.destinoLogin.set(destino);
    this.loginAberto.set(true);
  }

  fecharLogin(): void {
    this.loginAberto.set(false);
    this.destinoLogin.set(null);
  }

  /** Entra com e-mail e senha; falha de credencial responde 401 do backend. */
  async entrar(email: string, senha: string): Promise<void> {
    if (this.modo() !== 'local' || this.erroInicializacao()) {
      return;
    }
    const emailLimpo = email.trim();

    if (!emailLimpo || !senha) {
      return;
    }

    const credenciais: LoginRequest = { email: emailLimpo, password: senha };
    const token = await firstValueFrom(
      this.http.post(`${environment.apiUrl}/auth/login`, credenciais, {
        responseType: 'text',
      }),
    );

    // Sessão primeiro: o interceptor anexa o token à chamada do perfil.
    this.idSessao = novaSessao();
    this.registrarAvisoFechado(null);
    this.guardarToken(token);
    await this.carregarPerfil(emailLimpo);
  }

  async sair(): Promise<void> {
    if (this.modo() === 'entra') {
      // Falhas diferentes de 401 mantêm a sessão visível para permitir nova tentativa.
      try {
        await firstValueFrom(this.http.post<void>(`${environment.apiUrl}/auth/logout`, null));
      } catch (erro: unknown) {
        if (!erroDeAutenticacao(erro)) {
          throw erro;
        }
      }
    }
    this.limparSessao();
  }

  /** Um 401 nunca tenta refresh, novo login ou logout HTTP. */
  limparSessao(): void {
    this.sessaoCorporativa.set(false);
    this.csrf.limpar();

    this.idSessao = null;
    this.registrarAvisoFechado(null);
    salvarValor(CHAVE_SESSAO, null);
    this.usuarioInterno.set(null);
    this.tokenInterno.set(null);
    this.perfilInterno.set(null);
    salvarValor(CHAVE_USUARIO, null);
    salvarValor(CHAVE_TOKEN, null);
    salvarValor(CHAVE_PERFIL, null);
  }

  private guardarToken(token: string): void {
    this.tokenInterno.set(token);
    salvarValor(CHAVE_TOKEN, token);
  }

  private async carregarPerfil(nomeAlternativo: string): Promise<void> {
    try {
      const perfil = await firstValueFrom(
        this.http.get<{ nome: string | null; perfilUsuario?: PerfilUsuario }>(
          `${environment.apiUrl}/api/usuarios/me`,
        ),
      );

      this.usuarioInterno.set(perfil.nome?.trim() || nomeAlternativo);
      this.perfilInterno.set(perfil.perfilUsuario ?? 'USER');
      salvarValor(CHAVE_USUARIO, this.usuarioInterno());
      salvarValor(CHAVE_PERFIL, this.perfilInterno());
    } catch (erro: unknown) {
      if (erroDeAutenticacao(erro)) {
        this.limparSessao();
        throw erro;
      }
      // Perfil indisponível: o login segue com o e-mail digitado, sem perfil de admin.

      this.usuarioInterno.set(nomeAlternativo);
      this.perfilInterno.set(null);
      salvarValor(CHAVE_USUARIO, nomeAlternativo);
      salvarValor(CHAVE_PERFIL, null);
    }
  }
}

// Identifica o login no navegador sem gravar a credencial no aviso.
function novaSessao(): string {
  const id = crypto.getRandomValues(new Uint32Array(4)).join('-');
  salvarValor(CHAVE_SESSAO, id);
  return id;
}

type Armazenamento = 'localStorage' | 'sessionStorage';

function lerValor(chave: string, armazenamento: Armazenamento = 'localStorage'): string | null {
  try {
    return window[armazenamento].getItem(chave);
  } catch {
    return null;
  }
}

/** Lê o perfil salvo; valores desconhecidos caem como sessão sem perfil. */
function lerPerfil(chave: string): PerfilUsuario | null {
  const valor = lerValor(chave);
  return valor === 'ADMIN' || valor === 'USER' ? valor : null;
}

function salvarValor(
  chave: string,
  valor: string | null,
  armazenamento: Armazenamento = 'localStorage',
): void {
  try {
    if (valor === null) {
      window[armazenamento].removeItem(chave);
    } else {
      window[armazenamento].setItem(chave, valor);
    }
  } catch {
    // Armazenamento indisponível: a sessão vale só na memória.
  }
}
