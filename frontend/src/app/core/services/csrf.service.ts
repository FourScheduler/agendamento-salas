import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { environment } from '../../../environments/environment';

export interface TokenCsrf {
  token: string;
  headerName: string;
}

/** Token apenas em memória; chamadas simultâneas compartilham a mesma consulta. */
@Injectable({ providedIn: 'root' })
export class CsrfService {
  private readonly http = inject(HttpClient);
  private consulta?: Promise<TokenCsrf>;

  carregar(): Promise<TokenCsrf> {
    return (this.consulta ??= firstValueFrom(
      this.http.get<TokenCsrf>(`${environment.apiUrl}/auth/csrf`, { withCredentials: true }),
    )
      .then((csrf) => {
        if (!csrf.token || csrf.headerName !== 'X-XSRF-TOKEN') {
          throw new Error('Resposta CSRF inválida.');
        }
        return csrf;
      })
      .catch((erro: unknown) => {
        this.limpar();
        throw erro;
      }));
  }

  limpar(): void {
    this.consulta = undefined;
  }
}
