import { Component, inject, signal } from '@angular/core';
import { AuthService } from '../../core/services/auth.service';

/**
 * Tela inicial: entrada com a conta Microsoft (ainda mockada) ou, por enquanto
 * e só para teste, com e-mail e senha pelo modal da topbar. Ela sempre abre,
 * mesmo com uma sessão salva no navegador; o acesso ao agendamento vem de um
 * novo login ou da navegação direta.
 */

@Component({
  selector: 'app-login',
  templateUrl: './login.html',
  styleUrl: './login.css',
})
export class Login {
  private readonly auth = inject(AuthService);

  readonly aviso = signal<string | null>(null);


  /** Mockado: o SSO ainda não existe no backend, então não há chamada HTTP. */
  entrarComMicrosoft(): void {
    this.aviso.set(
      'O login com a Microsoft ainda não está disponível. Use o e-mail e a senha por enquanto.',
    );
  }

  /** Abre o modal de e-mail e senha; ao autenticar, segue para a tela do perfil. */
  entrarComEmail(): void {
    this.aviso.set(null);
    this.auth.abrirLogin('agendamento');
  }
}

