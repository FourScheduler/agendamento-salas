import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { AuthService } from '../../core/services/auth.service';

/**
 * Tela inicial: entrada com a conta Microsoft (Entra ID) ou, para teste, com
 * e-mail e senha pelo modal da topbar. Ela sempre abre, mesmo com uma sessão
 * salva no navegador.
 *
 * O botão Microsoft navega para o backend (`/oauth2/authorization/entra`, pelo
 * proxy da porta 4200). Depois do retorno, o backend devolve o navegador a
 * `/login?microsoft=<status>`, e esta tela troca a identidade validada pelo
 * token da aplicação.
 */
@Component({
  selector: 'app-login',
  templateUrl: './login.html',
  styleUrl: './login.css',
})
export class Login implements OnInit {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  /** Início do fluxo: caminho relativo, para manter o mesmo host da sessão. */
  readonly urlMicrosoft = '/oauth2/authorization/entra';
  readonly aviso = signal<string | null>(null);
  readonly conectandoMicrosoft = signal(false);

  ngOnInit(): void {
    const status = this.route.snapshot.queryParamMap.get('microsoft');
    if (!status) {
      return;
    }

    switch (status) {
      case 'sucesso':
        void this.concluirMicrosoft();
        break;
      case 'cancelado':
        this.aviso.set('O login com a Microsoft foi cancelado. Você pode tentar novamente.');
        break;
      case 'indisponivel':
        this.aviso.set('O acesso com a Microsoft está indisponível neste ambiente.');
        break;
      default:
        this.aviso.set('Não foi possível entrar com a Microsoft. Tente novamente.');
    }
  }

  /** Impede um segundo clique enquanto o login anterior está sendo concluído. */
  iniciarMicrosoft(evento: Event): void {
    if (this.conectandoMicrosoft()) {
      evento.preventDefault();
    }
  }

  /** Abre o modal de e-mail e senha; ao autenticar, segue para a tela do perfil. */
  entrarComEmail(): void {
    this.aviso.set(null);
    this.auth.abrirLogin('agendamento');
  }

  private async concluirMicrosoft(): Promise<void> {
    this.conectandoMicrosoft.set(true);
    try {
      await this.auth.concluirLoginMicrosoft();
      const destino = this.auth.ehAdmin() ? '/agendamento-admin' : '/agendamento';
      await this.router.navigate([destino], { replaceUrl: true });
    } catch (erro) {
      this.aviso.set(
        erro instanceof HttpErrorResponse && erro.status === 403
          ? 'O acesso Microsoft não foi autorizado. Verifique a atribuição ao aplicativo com a TI.'
          : 'Não foi possível concluir o login com a Microsoft. Tente novamente.',
      );

    } finally {
      this.conectandoMicrosoft.set(false);
    }
  }
}
