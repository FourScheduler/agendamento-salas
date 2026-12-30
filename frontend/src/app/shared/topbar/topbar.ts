import {
  Component,
  ElementRef,

  computed,
  inject,
  signal,

} from '@angular/core';
import { NavigationEnd, Router, RouterLink } from '@angular/router';
import { AuthService } from '../../core/services/auth.service';

import { toSignal } from '@angular/core/rxjs-interop';
import { filter, map } from 'rxjs';

@Component({
  selector: 'app-topbar',
  imports: [RouterLink],
  templateUrl: './topbar.html',
  styleUrl: './topbar.css',
  host: {
    '(document:click)': 'fecharMenuPerfilAoClicarFora($event)',
  },
})
export class Topbar {
  private readonly auth = inject(AuthService);

  private readonly router = inject(Router);
  private readonly hostElement = inject(ElementRef<HTMLElement>);

  readonly usuario = this.auth.usuario;
  readonly autenticado = this.auth.autenticado;


  /** A barra some na tela de login, que tem identidade visual própria. */
  readonly exibirBarra = toSignal(
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      map((event) => !/^\/login(?:\/|[?#]|$)/.test(event.urlAfterRedirects)),
    ),
    { initialValue: !/^\/login(?:\/|[?#]|$)/.test(this.router.url) },
  );

  readonly exibirLocalizacao = toSignal(
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      map(
        (event) =>
          /^\/(?:agendamento(?:-admin)?|minhas-reservas)(?:\/|[?#]|$)/.test(
            event.urlAfterRedirects,
          ),
      ),
    ),
    {
      initialValue: /^\/(?:agendamento(?:-admin)?|minhas-reservas)(?:\/|[?#]|$)/.test(
        this.router.url,
      ),
    },
  );

  readonly menuPerfilAberto = signal(false);


  readonly iniciais = computed(() => {
    const nome = this.usuario();
    if (!nome) {
      return '';
    }

    return nome
      .trim()
      .split(/\s+/)
      .filter((parte) => parte.length > 0)
      .slice(0, 2)
      .map((parte) => parte.charAt(0))
      .join('')
      .toUpperCase();
  });

  abrirLogin(): void {
    this.auth.abrirLogin();
  }


  alternarMenuPerfil(): void {
    this.menuPerfilAberto.update((aberto) => !aberto);
  }

  fecharMenuPerfil(): void {
    this.menuPerfilAberto.set(false);
  }

  fecharMenuPerfilAoClicarFora(event: MouseEvent): void {
    if (!this.menuPerfilAberto()) {
      return;
    }

    const perfil = this.hostElement.nativeElement.querySelector('.topbar__perfil');
    if (!perfil || !event.composedPath().includes(perfil)) {
      this.fecharMenuPerfil();
    }
  }



  sair(): void {
    this.fecharMenuPerfil();
    this.auth.sair();
    // Encerrar a sessão devolve o usuário à tela de login; sem login não se
    // entra nas telas de agendamento.
    void this.router.navigate(['/login']);

  }
}
