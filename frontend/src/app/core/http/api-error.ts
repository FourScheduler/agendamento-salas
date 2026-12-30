import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { Injector, inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';
import { ApiError, ErroResposta } from '../models/api.models';
import { AuthService } from '../services/auth.service';


const MENSAGENS_PADRAO: Record<number, string> = {
  0: 'Não foi possível conectar ao servidor.',
  400: 'Não foi possível processar a solicitação.',
  401: 'Faça login para continuar.',
  403: 'Você não tem permissão para esta ação.',
  404: 'Recurso não encontrado.',
  409: 'A operação conflita com um registro existente.',
  500: 'Erro interno inesperado. Tente novamente.',
};

export function paraApiError(erro: unknown): ApiError {
  if (erro instanceof HttpErrorResponse) {
    const corpo = corpoEmJson(erro.error);
    if (ehErroResposta(corpo)) {
      return { status: corpo.status, message: corpo.message };
    }
    return { status: erro.status, message: mensagemDeStatus(erro.status) };
  }

  return { status: 0, message: MENSAGENS_PADRAO[0] };
}

/**
 * Endpoints com responseType 'text' (ex.: /auth/sso/sessao) recebem o corpo de erro

 * como string; converte o JSON para objeto antes de validar o formato padrão.
 */
function corpoEmJson(corpo: unknown): unknown {
  if (typeof corpo !== 'string' || !corpo.trimStart().startsWith('{')) {
    return corpo;
  }
  try {
    return JSON.parse(corpo);
  } catch {
    return corpo;
  }
}

/** O 401 da troca SSO não significa que a sessão atual venceu. */
const URLS_DE_LOGIN = ['/auth/sso/sessao'];


/**
 * Converte os erros para o modelo da aplicação. Quando a API recusa o token (401) de uma
 * sessão aberta — a sessão tem duração fixa por perfil —, encerra a sessão e abre o login.
 */
export const apiErrorInterceptor: HttpInterceptorFn = (requisicao, proximo) => {
  const injetor = inject(Injector);
  return proximo(requisicao).pipe(
    catchError((erro) => {
      const sessaoVencida =
        erro instanceof HttpErrorResponse &&
        erro.status === 401 &&
        !URLS_DE_LOGIN.some((fim) => requisicao.url.includes(fim));
      if (sessaoVencida) {
        const auth = injetor.get(AuthService);
        if (auth.autenticado()) {
          auth.sair();
          auth.abrirLogin();
        }
      }
      return throwError(() => paraApiError(erro));
    }),
  );
};


function ehErroResposta(corpo: unknown): corpo is ErroResposta {
  if (typeof corpo !== 'object' || corpo === null) {
    return false;
  }

  const candidato = corpo as Partial<ErroResposta>;
  return typeof candidato.message === 'string' && typeof candidato.status === 'number';
}

function mensagemDeStatus(status: number): string {
  return MENSAGENS_PADRAO[status] ?? MENSAGENS_PADRAO[500];
}

export function mensagemDeErro(erro: unknown): string {
  if (erro && typeof erro === 'object' && 'message' in erro) {
    const mensagem = (erro as ApiError).message;
    if (typeof mensagem === 'string' && mensagem.length > 0) {
      return mensagem;
    }
  }

  return MENSAGENS_PADRAO[500];
}

export function erroDeAutenticacao(erro: unknown): boolean {
  return typeof erro === 'object' && erro !== null && 'status' in erro && erro.status === 401;
}
