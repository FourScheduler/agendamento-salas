import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';

import { HttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { Router } from '@angular/router';
import { environment } from '../../../environments/environment';
import { PerfilUsuario } from '../models/api.models';


const CHAVE_USUARIO = 'fourscheduler.usuario';
const CHAVE_TOKEN = 'fourscheduler.token';
const CHAVE_PERFIL = 'fourscheduler.perfil';
const CHAVE_SESSAO = 'fourscheduler.sessao';
const CHAVE_AVISO = 'fourscheduler.avisoRegrasFechado';
const CHAVE_ORIGEM = 'fourscheduler.origem';


/**
 * Sessão Microsoft. O nome e o perfil vêm de /api/usuarios/me; se o perfil
 * estiver indisponível, a sessão segue sem privilégios de administrador.


 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  private temporizadorVencimento: ReturnType<typeof setTimeout> | null = null;


  private readonly usuarioInterno = signal<string | null>(lerValor(CHAVE_USUARIO));
  private readonly tokenInterno = signal<string | null>(lerValor(CHAVE_TOKEN));
  private readonly perfilInterno = signal<PerfilUsuario | null>(lerPerfil(CHAVE_PERFIL));
  private readonly origemMicrosoft = signal(lerValor(CHAVE_ORIGEM) === 'microsoft');
  readonly microsoft = this.origemMicrosoft.asReadonly();

  // Sessões já abertas antes desta versão recebem um identificador na primeira leitura.
  private idSessao = this.tokenInterno() ? lerValor(CHAVE_SESSAO) ?? novaSessao() : null;
  private readonly sessaoDoAvisoFechado = signal(lerValor(CHAVE_AVISO, 'sessionStorage'));

  readonly usuario = this.usuarioInterno.asReadonly();
  readonly token = this.tokenInterno.asReadonly();
  readonly perfil = this.perfilInterno.asReadonly();
  readonly autenticado = computed(() => this.tokenInterno() !== null);
  readonly ehAdmin = computed(() => this.perfilInterno() === 'ADMIN');
  readonly exibirAvisoRegras = computed(
    () => this.autenticado() && this.perfil() === 'USER' && this.sessaoDoAvisoFechado() !== this.idSessao,
  );

  constructor() {
    this.agendarVencimento();
    const verificarAoVoltar = () => this.agendarVencimento();
    window.addEventListener('focus', verificarAoVoltar);
    document.addEventListener('visibilitychange', verificarAoVoltar);
    this.destroyRef.onDestroy(() => {
      this.cancelarTemporizador();
      window.removeEventListener('focus', verificarAoVoltar);
      document.removeEventListener('visibilitychange', verificarAoVoltar);
    });
  }

  /** O servidor continua sendo a autoridade: o relógio local só antecipa o aviso. */
  private agendarVencimento(): void {
    this.cancelarTemporizador();
    const token = this.tokenInterno();
    if (!token) return;
    const expiraEm = vencimentoJwt(token);
    if (expiraEm === null) return; // Tokens legados sem exp dependem do 401 da API.

    const restante = expiraEm - Date.now();
    if (restante <= 0) {
      this.sair();
      this.abrirLogin();
      return;
    }
    // setTimeout não aceita intervalos maiores que 2^31-1 ms.
    this.temporizadorVencimento = setTimeout(() => this.agendarVencimento(), Math.min(restante, 2_147_483_647));
  }

  private cancelarTemporizador(): void {
    if (this.temporizadorVencimento !== null) {
      clearTimeout(this.temporizadorVencimento);
      this.temporizadorVencimento = null;
    }
  }

  fecharAvisoRegras(): void {

    this.registrarAvisoFechado(this.idSessao);
  }

  private registrarAvisoFechado(sessao: string | null): void {
    this.sessaoDoAvisoFechado.set(sessao);
    salvarValor(CHAVE_AVISO, sessao, 'sessionStorage');
  }

  /** Devolve o usuário à entrada Microsoft após expiração ou 401 da API. */
  abrirLogin(): void {
    void this.router.navigate(['/login']);
  }


  /**
   * Conclui o login com a Microsoft depois que o backend validou o retorno. A
   * troca usa caminho relativo (mesmo host do navegador, 4200 no dev) para que
   * o cookie de sessão curta do backend acompanhe a chamada; o token devolvido
   * é um JWT próprio da identidade Microsoft, sem dependência de usuário local.
   */

  async concluirLoginMicrosoft(): Promise<void> {
    const token = await firstValueFrom(
      this.http.post('/api/auth/sso/sessao', {}, { responseType: 'text', withCredentials: true }),
    );

    this.idSessao = novaSessao();
    this.registrarAvisoFechado(null);
    this.origemMicrosoft.set(true);
    salvarValor(CHAVE_ORIGEM, 'microsoft');
    this.guardarToken(token);
    await this.carregarPerfil('Usuário Microsoft');

  }

  sair(): void {
    this.cancelarTemporizador();
    this.idSessao = null;

    this.registrarAvisoFechado(null);
    salvarValor(CHAVE_SESSAO, null);
    this.usuarioInterno.set(null);
    this.tokenInterno.set(null);
    this.perfilInterno.set(null);
    this.origemMicrosoft.set(false);
    salvarValor(CHAVE_ORIGEM, null);
    salvarValor(CHAVE_USUARIO, null);

    salvarValor(CHAVE_TOKEN, null);
    salvarValor(CHAVE_PERFIL, null);
  }

  private guardarToken(token: string): void {
    this.tokenInterno.set(token);
    salvarValor(CHAVE_TOKEN, token);
    this.agendarVencimento();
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
    } catch {
      // Perfil indisponível: a sessão Microsoft segue sem perfil de admin.

      this.usuarioInterno.set(nomeAlternativo);
      this.perfilInterno.set(null);
      salvarValor(CHAVE_USUARIO, nomeAlternativo);
      salvarValor(CHAVE_PERFIL, null);
    }
  }
}

/** Lê apenas o prazo do JWT; a validação da assinatura e autorização cabem ao backend. */
function vencimentoJwt(token: string): number | null {
  try {
    const payload = token.split('.')[1];
    if (!payload) return null;
    const dados: unknown = JSON.parse(atob(payload.replace(/-/g, '+').replace(/_/g, '/')));
    if (!dados || typeof dados !== 'object' || !('exp' in dados)) return null;
    const exp = (dados as { exp: unknown }).exp;
    return typeof exp === 'number' && Number.isFinite(exp) ? exp * 1000 : null;
  } catch {
    return null;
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
