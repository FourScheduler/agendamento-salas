# Autenticação Microsoft Entra ID — issue #202

## Status e escopo

Este documento registra o contrato da [issue #202](https://github.com/FourScheduler/agendamento-salas/issues/202). Backend e frontend possuem implementação local no workspace; as evidências automatizadas abaixo não equivalem a contato com a TI nem a homologação com o tenant corporativo.
 A aprovação depende das evidências da seção de testes.

A issue introduz login corporativo OIDC **single tenant**, sessão no backend e vínculo técnico com o modelo atual de usuários. Não inclui Microsoft Graph, Exchange, permissões de calendário, remoção do MySQL nem migração das contas locais. O modo local continua disponível para desenvolvimento. Veja também [arquitetura](arquitetura.md) e [contratos da API](contratos-api.md).

## Configuração por ambiente

| Variável | Valor ou regra |
|---|---|
| `APP_AUTH_MODE` | `local` ou `entra`. Padrão em desenvolvimento: `local`; no profile `prod`: `entra`. |
| `APP_FRONTEND_URL` | `http://localhost:4200` no ambiente local; origem autorizada do portal no ambiente publicado. |
| `ENTRA_TENANT_ID` | UUID do tenant corporativo permitido. Obrigatório em modo `entra`. |
| `ENTRA_CLIENT_ID` | UUID da App Registration. Obrigatório em modo `entra`. |
| `ENTRA_CLIENT_SECRET` | Credencial confidencial, fornecida por cofre/ambiente autorizado, somente ao backend. Obrigatória em modo `entra`. |
| `ENTRA_REDIRECT_URI` | `http://localhost:8080/login/oauth2/code/entra` no ambiente local; URI exata cadastrada para cada ambiente. |

O modo efetivo é consultado em `GET /auth/config`; o frontend não deve inferi-lo pelo profile ou pela presença de um token antigo. As demais configurações locais, como banco e JWT do modo `local`, continuam no guia do [README](../README.md).

Exemplo de valores **não secretos** para desenvolvimento com Entra (substituir os UUIDs pelos identificadores autorizados):

```dotenv
APP_AUTH_MODE=entra
APP_FRONTEND_URL=http://localhost:4200
ENTRA_TENANT_ID=11111111-1111-4111-8111-111111111111
ENTRA_CLIENT_ID=22222222-2222-4222-8222-222222222222
ENTRA_REDIRECT_URI=http://localhost:8080/login/oauth2/code/entra
```

Injetar `ENTRA_CLIENT_SECRET` separadamente pelo mecanismo seguro do ambiente. Não copiar credenciais reais para este documento, exemplos versionados, navegador, logs ou evidências de testes. Em produção, usar HTTPS no portal e no backend, com redirect URI correspondente e cookie `Secure`.

## Fluxo e responsabilidades

1. O Angular consulta `GET /auth/config` e oferece o login correspondente ao modo.
2. Em `entra`, o navegador navega para `/oauth2/authorization/entra` no backend. Não é uma chamada AJAX de login nem um fluxo de tokens no Angular.
3. O Spring Security inicia o Authorization Code OIDC no tenant configurado, com os únicos scopes `openid profile email`.
4. A Microsoft devolve o código ao backend em `/login/oauth2/code/entra`. O backend troca o código e valida o ID token pelo suporte padrão do Spring Security: assinatura, `issuer`, `audience`, `nonce` e `exp`, além da correlação `state` do fluxo. O backend verifica a assinatura da Microsoft; não assina o ID token recebido.
5. Após validar as claims e vincular o usuário, o backend abre a sessão e redireciona para `${APP_FRONTEND_URL}/portal?login=success`. Falhas de autenticação retornam ao portal com `login=error`, sem expor tokens ou detalhes sensíveis na URL.
6. O Angular consulta `GET /api/usuarios/me` com cookies para obter o modelo atual de nome e perfil. O parâmetro `login=success` não é prova de autenticação: a sessão deve ser confirmada pela API.
7. Operações mutáveis autenticadas por cookie usam o token obtido em `GET /auth/csrf`, no header cujo nome é devolvido pela API. O logout é `POST /auth/logout`, também protegido por CSRF.

O frontend chama somente o backend para os dados do produto. Não recebe o client secret nem armazena ID/access tokens do Entra para autenticar chamadas à API. Não solicitar `offline_access`, não renovar via refresh token e não chamar Graph nesta issue.

## Identidade, elegibilidade e autorização

| Dado | Regra do contrato |
|---|---|
| `tid` | Obrigatório e UUID válido; deve corresponder ao tenant permitido. |
| `oid` | Obrigatório e UUID válido; identifica o objeto do usuário naquele tenant. |
| `acct` | A claim é opcional na configuração padrão da Microsoft, mas **obrigatória neste aplicativo**, com valor de membro `0`. Ausência ou indicação de convidado é recusada. |
| `roles` | Somente o array `roles` contendo exatamente `ADMIN` concede perfil administrativo. Sem essa role, o membro elegível recebe `USER`. |
| E-mail/nome | Dados de apresentação; e-mail corporativo não é identidade nem critério de vínculo ou de promoção a administrador. |

Convidados não são aceitos, mesmo que tenham e-mail corporativo aparente ou uma role atribuída. O backend não deve deduzir `ADMIN` de domínio de e-mail, nome, grupos isoladamente ou perfil local antigo. Quando a TI atribui a App Role a um grupo, a autorização do aplicativo continua dependendo de `ADMIN` no array `roles` do token.

### Provisionamento JIT e compatibilidade local

No primeiro login aceito, o backend cria um vínculo técnico em `usuarios` por **`tenantId`/`objectId`**, derivados de `tid`/`oid`. Logins seguintes reutilizam esse vínculo. Não há cadastro interativo nem senha utilizável para esse usuário Entra. A presença de um registro em `usuarios` não habilita autenticação local.

Não unir automaticamente uma conta local e uma conta Entra por e-mail. Mudança de e-mail não deve criar outra identidade para o mesmo par; um `oid` diferente não deve assumir a conta anterior por compartilhar o e-mail. O `id` local permanece como referência técnica compatível com os DTOs e reservas atuais; não substitui a chave corporativa.

Em modo `entra`, `POST /auth/login` está desativado e bearer JWT legado é recusado como credencial da API, sem fallback para senha. Em modo `local`, permanece o fluxo de desenvolvimento com e-mail/senha e JWT descrito no README.

## Sessão, expiração e operação

- Sessão no backend com cookie **HttpOnly**, **SameSite=Lax** e **Secure em produção**. JavaScript não deve acessar o cookie de sessão.
- Timeout de inatividade: **30 minutos**. Limite absoluto: o primeiro entre **30 minutos desde o login** e o **`exp` do ID token**. Atividade não amplia o limite absoluto.
- Não há refresh token, renovação silenciosa da sessão nem `offline_access`. Cada janela expirada exige novo fluxo de autenticação. Uma sessão SSO Microsoft ainda ativa pode facilitar esse fluxo; isso não significa pedir senha/MFA manualmente em toda janela.
- Alterações na App Role `ADMIN` passam a valer em novo login ou, para a sessão existente, até o fim da janela de no máximo 30 minutos, **mais a propagação no Entra**. Remover uma role no tenant não encerra imediatamente a sessão local.
- `POST /auth/logout` com CSRF válido invalida a sessão **local**. Não encerra a sessão SSO Microsoft; um próximo login pode entrar pela conta Microsoft ainda ativa. Não usar GET para logout.
- Nesta etapa há **uma instância com sessões em memória**. Reiniciar a instância invalida todas as sessões locais e é a medida operacional de revogação imediata dessas sessões. Para impedir novo acesso, tratar também a conta/atribuição no Entra e considerar sua propagação; reiniciar não revoga o SSO Microsoft nem bloqueia novo login por si só.
- Múltiplas instâncias exigem store de sessões protegido e política de revogação a definir com a TI. Não presumir compartilhamento de memória, alta disponibilidade ou logout global entre instâncias.

### Cookies, CORS e CSRF

Em `entra`, o Angular envia cookies nas chamadas ao backend (`withCredentials`/equivalente). CORS deve permitir a origem exata de `APP_FRONTEND_URL` e credenciais; não usar origem curinga com credenciais. Permitir o header CSRF retornado por `/auth/csrf` no preflight. Não tratar CORS como substituto de CSRF.

Antes de POST/PATCH/PUT/DELETE autenticado por sessão, obter `{ "token": "...", "headerName": "..." }` em `GET /auth/csrf` e enviar esse token no header informado. Obter novamente quando a sessão mudar. Não confundir o token CSRF, que o frontend precisa ler, com o cookie HttpOnly da sessão. Não fixar no cliente um nome de header não acordado.

`localhost:4200` e `localhost:8080` são origens diferentes: o teste local deve cobrir CORS e envio de cookies. Em produção, validar a topologia real do portal/API com `SameSite=Lax`; chamadas entre sites diferentes podem não enviar cookies. Não desabilitar `Secure` em produção nem trocar a política de cookie sem revisão do contrato.

## Checklist para a TI e preparação de homologação

Checklist a executar com responsáveis autorizados; **não indica que a TI já foi contatada ou que os itens estejam concluídos**.

- [ ] Criar/confirmar App Registration do tipo **Web**, confidencial e **single tenant** (somente o diretório corporativo).
- [ ] Informar `tenantId` e `clientId` como UUIDs e cadastrar as redirect URIs exatas por ambiente, incluindo `http://localhost:8080/login/oauth2/code/entra` para teste local autorizado e HTTPS nos ambientes publicados.
- [ ] Adicionar `acct` às **optional claims do ID token**. Confirmar membro com `acct=0`; convidados e ausência de `acct` devem ser recusados pelo produto.
- [ ] Definir App Role com valor **`ADMIN`** e atribuí-la em **Enterprise applications** às duas contas individuais administrativas autorizadas, diretamente ou por grupo aprovado. Verificar o array `roles` emitido para as contas, não apenas a tela de atribuição.
- [ ] Separar conta membro sem role administrativa e conta convidada para testes negativos; não usar dados reais desnecessários nas evidências.
- [ ] Disponibilizar client secret em cofre/ambiente autorizado, definir responsável, validade e rotação. Não enviar o valor em issue, README ou evidência.
- [ ] Confirmar origem do frontend, CORS com credenciais, header CSRF, HTTPS e flags do cookie no ambiente publicado.
- [ ] Confirmar operação inicial em uma instância e procedimento autorizado de reinício para invalidar sessões; definir store protegido antes de escalar horizontalmente.
- [ ] Solicitar somente `openid profile email`. Não incluir permissões Graph, `Calendars.ReadWrite` ou `offline_access` na entrega da #202.

## Roteiro de testes e homologação

Na homologação, registrar ambiente, versão/commit, modo, resultado esperado/obtido, executor e evidência sanitizada por caso.
 Não anexar client secret, cookies, códigos de autorização, tokens completos ou dados pessoais desnecessários. Marcar cada caso como aprovado, reprovado ou bloqueado; o registro de execução local abaixo não aprova automaticamente todos os casos deste roteiro.


### Testes automatizados e locais

| Caso | Procedimento | Resultado esperado |
|---|---|---|
| Seleção de modo | Executar dev sem `APP_AUTH_MODE`, depois com `entra`; verificar também o default de `prod` em teste de configuração. | Dev usa `local`; `prod` usa `entra`; `/auth/config` informa o modo efetivo. |
| Regressão local | Em `local`, entrar com usuário fictício pelo modal, consultar perfil e acessar as telas do perfil. | JWT e fluxo de demonstração preservados; nenhuma dependência do tenant para testar localmente. |
| Sem sessão / bearer legado | Em `entra`, consultar API protegida sem cookie e depois apenas com JWT local antigo; tentar `/auth/login`. | Sem acesso autenticado (`401` nas APIs protegidas); login local não autentica em `entra`. |
| Validação OIDC | Em testes controlados da cadeia de segurança, simular issuer/audience incorretos, assinatura inválida, token expirado, nonce e state divergentes. | Todas as tentativas recusadas; sem sessão ou vínculo JIT decorrente de token inválido. |
| Elegibilidade | Simular `tid`/`oid` ausentes ou inválidos, tenant diferente, `acct` ausente ou guest. | Login recusado; sem acesso à API. |
| Role | Testar membro com `roles: ["ADMIN"]`, sem `roles`, com outra role e com representação que não seja o array esperado. | Só o array contendo `ADMIN` concede administração; membro elegível sem ela é `USER`. |
| Vínculo JIT | Repetir login do mesmo par, alterar e-mail e testar outro `oid` com mesmo e-mail. | Reutiliza apenas o mesmo par `tenantId`/`objectId`; não une identidades por e-mail nem cria senha utilizável. |
| CSRF | Obter token/header; enviar mutação e logout com token correto, ausente e incorreto. | Token válido permite a operação autorizada; ausente/incorreto recusa (`403`), sem aplicar a mutação. |
| Expiração | Controlar relógio em teste: inatividade, atividade contínua e ID token com `exp` anterior ao limite absoluto. | Expira no primeiro limite aplicável; tráfego não renova além de 30 minutos do login; não há refresh. |
| Logout/reinício | Fazer logout válido e reutilizar cookie; em cenário separado reiniciar a instância e reutilizar sessão anterior. | Sessão local invalidada em ambos; cookie antigo não recupera acesso. |

Executar as suítes backend/frontend pelos comandos do [README](../README.md#como-testar), além dos casos específicos adicionados pela implementação. Mocks são úteis para claims inválidas e relógio; não substituem a prova do fluxo com o tenant real. Não tentar forjar tokens reais nem enfraquecer validações para homologar.

### Evidências da execução local — 04/12/2026

Execução no Windows, branch `develop`, com alterações ainda não commitadas e trabalho preexistente preservado. Maven executado com Java 21.0.11; frontend com Node 22.14.0/npm 10.9.2 e dependências já presentes (`npm ci` não foi executado nesta validação). Os testes do backend usam H2/perfil `test`, identidades fictícias e JWKS local; não utilizam credenciais do tenant corporativo.

| Verificação | Comando no diretório indicado | Resultado |
|---|---|---|
| Backend | `backend`: `mvnw.cmd --batch-mode clean test -Dstyle.color=never` | `BUILD SUCCESS`: 221 testes, zero falhas, erros ou ignorados; 51 testes nas classes Entra. |
| Frontend — testes | `frontend`: `npm.cmd test -- --watch=false --progress=false` | 261 testes aprovados em 20 arquivos; nenhuma falha. |
| Frontend — build | `frontend`: `npm.cmd run build -- --progress=false` | Sucesso; bundle inicial de 433,25 kB (107,09 kB estimados na transferência). Quatro avisos de budget CSS, detalhados abaixo. |
| Whitespace do diff rastreado | `git diff --check` | Sem erros após normalizar o EOF de `.env.example`; permanecem avisos de conversão LF/CRLF do Git. |

O build mantém avisos de CSS acima do budget de 4 kB: `painel-reserva.css` (4,65 kB), `topbar.css` (5,41 kB), `mapa-salas.css` (7,24 kB) e `minhas-reservas.css` (4,45 kB). Não impedem o build e não foram tratados nesta etapa de autenticação.


Falhas reproduzidas e corrigidas nos testes, sem alterar regras de produção:

- `EntraOidcValidationTest`: o parâmetro `state` extraído da URL ainda continha `%3D`; MockMvc recebia o valor codificado e barrava até o controle positivo antes do cliente sentinela. A query é agora decodificada como no navegador.
- `agendamento.spec.ts`: o caso de conversa dependia do relógio real; “amanhã” podia cair no fim de semana e ser corretamente recusado. O teste usa uma segunda-feira fixa.
- `agendamento-admin.spec.ts`: o seletor procurava `Componivel 01`, mas o mapa renderiza `Comp. 01`. O teste passou a procurar o rótulo abreviado existente, sem alterar a interface.


### Homologação com tenant autorizado


1. Concluir o checklist da TI e configurar o ambiente sem expor segredos. Confirmar `/auth/config` com `mode=entra` e as URIs do ambiente.
2. Iniciar em `/oauth2/authorization/entra`, completar login de membro e verificar callback e retorno a `/portal?login=success`. Confirmar perfil por `/api/usuarios/me` via cookie e vínculo técnico único no backend.
3. Cancelar/falhar o login: verificar retorno ao portal com `login=error` e ausência de nova sessão autenticada. Manipular o parâmetro de retorno manualmente não deve conceder acesso.
4. Testar as **duas contas administrativas** e uma conta membro comum: só as duas contas com `ADMIN` em `roles` acessam a administração; membro comum recebe `403` em operações administrativas. Validar também convidado recusado e, em ambiente controlado, ausência de `acct` recusada.
5. Conferir no navegador cookie HttpOnly, SameSite=Lax, Secure em produção, cookies nas chamadas e preflight/CORS. Confirmar CSRF com e sem header e ausência de tokens/segredos no armazenamento do frontend e nas URLs de retorno.
6. Validar expiração por inatividade e limite absoluto, inclusive com uso contínuo. Ao expirar, API protegida retorna `401` e o usuário inicia novo fluxo; nenhum refresh/offline access é solicitado.
7. Remover/adicionar `ADMIN` em conta de teste autorizada, aguardar propagação e comparar sessão existente com novo login. Registrar a janela observada, sem prometer revogação instantânea pelo Entra.
8. Executar logout protegido por CSRF, verificar que a API deixou de autenticar a sessão e que a sessão Microsoft pode permanecer ativa. Validar reinício operacional apenas em ambiente autorizado, registrando impacto em todas as sessões da instância.
9. Registrar resultados e bloqueios antes de aprovar. Homologação de calendário, conflitos com Outlook, caixas e cancelamento Exchange pertence às issues posteriores e não é critério de entrega Graph da #202.

## Limites e pendências explícitas

- Implementação e testes locais não substituem a homologação integrada com o tenant e navegador reais.
- A suíte atual não demonstra um callback OIDC bem-sucedido completo nem rejeição de nonce por esse fluxo. O controle de state válido interrompe intencionalmente a troca de código com um cliente sentinela; não representa login real.
- O filtro de limite absoluto é testado com deadlines de sessão; expiração por inatividade no container, cálculo do menor limite no sucesso OIDC, flags de cookie no navegador, CORS na topologia publicada e reinício operacional ainda exigem validação integrada.

- Contato com a TI, configuração do tenant, credenciais e homologação não são comprovados por este documento.
- Não há Graph nesta issue, refresh token, logout do SSO Microsoft ou revogação remota instantânea de sessões locais.
- Sessões em memória limitam a operação a uma instância. Store protegido e estratégia multi-instância dependem de definição com a TI.
- Contrato HTTP implementado: cookie de sessão `JSESSIONID`, header CSRF `X-XSRF-TOKEN` (também retornado em `/auth/csrf`) e logout `204` sem corpo, com exclusão do cookie. Login local é recusado em `entra`: sem sessão pode retornar `401`; com sessão e CSRF válido retorna `403`; CSRF inválido retorna `403`. Falha OIDC redireciona para `/portal?login=error`. Ver [contratos da API](contratos-api.md).

