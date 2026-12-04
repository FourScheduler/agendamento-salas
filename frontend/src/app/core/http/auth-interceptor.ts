import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, from, switchMap, throwError } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AuthService } from '../services/auth.service';
import { CsrfService } from '../services/csrf.service';
import { erroDeAutenticacao } from './api-error';

/** Compara origem e limite de caminho, não apenas um prefixo textual. */
export function pertenceAoBackend(url: string): boolean {
  const base = new URL(environment.apiUrl, window.location.origin);
  const destino = new URL(url, window.location.origin);
  const caminho = base.pathname.replace(/\/$/, '');
  return (
    destino.origin === base.origin &&
    (destino.pathname === caminho || destino.pathname.startsWith(`${caminho}/`))
  );
}

export const authInterceptor: HttpInterceptorFn = (requisicao, proximo) => {
  if (!pertenceAoBackend(requisicao.url)) {
    return proximo(requisicao);
  }

  const auth = inject(AuthService);
  const csrf = inject(CsrfService);
  const corporativo = auth.modo() === 'entra';
  const url = new URL(requisicao.url, window.location.origin);
  const base = new URL(environment.apiUrl, window.location.origin).pathname.replace(/\/$/, '');
  const endpoint = url.pathname.slice(base.length);
  let pedido = requisicao.clone({ withCredentials: true });
  if (!corporativo && auth.token() && !endpoint.startsWith('/auth/')) {
    pedido = pedido.clone({ setHeaders: { Authorization: `Bearer ${auth.token()}` } });
  }

  const mutacao = !['GET', 'HEAD', 'OPTIONS'].includes(pedido.method);
  const resposta =
    corporativo && mutacao
      ? from(csrf.carregar()).pipe(
          switchMap((token) =>
            proximo(pedido.clone({ setHeaders: { [token.headerName]: token.token } })),
          ),
        )
      : proximo(pedido);

  return resposta.pipe(
    catchError((erro: unknown) => {
      // Credenciais locais rejeitadas não iniciam um ciclo de reautenticação.
      if (erroDeAutenticacao(erro) && endpoint !== '/auth/login') {
        auth.limparSessao();
      }
      return throwError(() => erro);
    }),
  );
};
