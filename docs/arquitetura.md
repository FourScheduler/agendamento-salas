# Arquitetura

## Estado atual

O Angular consulta a API Spring Boot. No fluxo local, o backend autentica com Spring Security e JWT e usa MySQL para usuários, salas, reservas, conversas e logs. `SalaService` e `AgendamentoService` acessam os dados por portas de repositório. O assistente usa o Ollama local. Os testes com o perfil `test` usam H2. O servidor Node em `mock/` atende a demonstração de busca do frontend.


A issue #202 define `APP_AUTH_MODE=local|entra`: `local` é o padrão dev e `entra` é o padrão do profile `prod`. O backend Entra está implementado no workspace, com homologação corporativa pendente.
 O [contrato de autenticação](autenticacao-entra.md) é a referência de configuração e homologação, não uma declaração de entrega ou validação com a TI. A persistência atual é mantida nesta etapa; Graph fica fora da #202.

## Segurança

### Modo local

As regras abaixo descrevem o fluxo local preservado para desenvolvimento.


- `POST /auth/login`, `GET /api/salas/disponiveis`, `GET /api/salas/ocupacoes` e `GET /api/salas/{id}` são públicos.
- `GET /api/usuarios`, `POST /api/usuarios` e `POST /api/salas/admin/criar` exigem perfil `ADMIN`.
- Qualquer outra rota (incluindo `/api/ollama/**` e `/api/agendamento/**`) exige token JWT válido.
- Sem token ou com token inválido a resposta é `401`; sem perfil adequado é `403`, ambos no modelo de erro padrão.
- O `JwtAuthenticationFilter` não autenta requisições com token inválido; a requisição segue a cadeia e cai no `401`.
- Recursos por usuário (conversas, reservas) são resolvidos pelo **token**, não pelo corpo da requisição: o backend compara o dono do recurso com o usuário autenticado e responde `403` em caso de acesso alheio.
- Após o login (e-mail e senha), o frontend busca o nome real do usuário em `GET /api/usuarios/me`; se falhar, mantém o e-mail digitado no login. O login pela topbar **permanece na página** em que o usuário está: quem direciona é o acesso do portal — com sessão, o clique em `Agendamento de Salas` abre `/agendamento` (`USER`) ou `/agendamento-admin` (`ADMIN`); sem sessão, o clique abre o próprio login e segue para a tela do perfil após autenticar (`AuthService.abrirLogin` e `destinoLogin`).
- As rotas de agendamento são protegidas por guards: `/agendamento` usa `authGuard` e `/agendamento-admin` usa `authGuard` + `adminGuard`; sem sessão o usuário volta ao `/portal`. O botão **Sair** limpa a sessão e também redireciona ao portal. Em `/minhas-reservas`, o botão de voltar segue o perfil (`ADMIN` → `/agendamento-admin`, `USER` → `/agendamento`).

### Modo Entra — contrato #202

- OIDC Authorization Code single tenant no backend, com Spring Security verificando assinatura Microsoft, issuer, audience, nonce e exp, além de state do fluxo. O frontend não gerencia tokens Entra. Somente scopes `openid profile email`, sem Graph, refresh token ou `offline_access`.
- Entrada `/oauth2/authorization/entra`, callback `/login/oauth2/code/entra`, retorno ao frontend `/portal?login=success` ou `login=error`. `GET /auth/config` informa `{mode}`; `GET /api/usuarios/me` mantém o DTO atual e usa cookies em `entra`.
- `tid` e `oid` são obrigatórios, UUIDs válidos e vinculados ao tenant permitido. A optional claim `acct` deve ser configurada no ID token e é obrigatória para o aplicativo: somente `0` (member); convidados ou ausência são recusados. Somente o array `roles` contendo `ADMIN` autoriza administração.
- JIT cria/reutiliza vínculo técnico em `usuarios` por `tenantId`/`objectId`, sem cadastro interativo ou senha utilizável. E-mail é apresentação, não identidade ou critério de associação a conta local.
- Autenticação das APIs por sessão; `POST /auth/login` fica desativado e bearer legado é recusado em `entra`. Recursos continuam limitados ao usuário autenticado e ao perfil, não ao dono declarado no corpo. Mutações e `POST /auth/logout` exigem CSRF (`GET /auth/csrf` retorna `{token,headerName}`).
- Cookie HttpOnly, SameSite=Lax, Secure em produção; CORS com origem exata do frontend e credenciais. Idle de 30 minutos e limite absoluto no primeiro entre 30 minutos desde o login e exp do ID token. Sem refresh: iniciar novo fluxo a cada janela expirada.
- Logout invalida somente a sessão local, não o SSO Microsoft. Alteração de `ADMIN` vale em novo login ou até o limite de 30 minutos da sessão, mais propagação Entra.
- Uma instância, sessões em memória. Revogação operacional imediata das sessões locais por reinício da instância (afeta todos; não bloqueia novo login por si só). Múltiplas instâncias exigem store protegido e revogação a definir com a TI.

Variáveis, checklist de App Registration/Enterprise applications, roteiro de testes e limites estão em [Autenticação Entra](autenticacao-entra.md). Contato com a TI e homologação permanecem sem comprovação nesta documentação.

## Estrutura do backend


`backend/src/main/java/br/com/foursys/agendamento_salas` é organizado por responsabilidade:

| Pacote | Responsabilidade |
|---|---|
| `controller` | HTTP, sem regra de negócio |
| `service` | regras de negócio |
| `domain` | entidades e registros do domínio |
| `repository` | acesso a dados (Spring Data JPA) |
| `dto` | payloads de entrada e saída das APIs |
| `exception` | exceções de negócio e `GlobalExceptionHandler` |
| `integration` | contratos de integração (calendário e IA), em issues futuras |
| `config`, `security` | configuração e segurança |

Erros seguem o modelo padrão de `docs/contratos-api.md`.

## Profiles

| Profile | Uso |
|---|---|
| `dev` | padrão em `spring-boot:run`; SQL e logs de debug; contrato #202: autenticação `local` por padrão |
| `prod` | produção; logs reduzidos; contrato #202: autenticação `entra` por padrão |
| `test` | testes automatizados; H2 em memória |


Os testes ativam o profile com `@ActiveProfiles("test")`. Novas classes de teste precisam do mesmo annotation.

O profile Maven `coverage` gera o relatório JaCoCo e valida cobertura mínima de 90% das linhas:

```powershell
cd backend
.\mvnw.cmd -Pcoverage test
```

O relatório HTML fica em `backend/target/site/jacoco/index.html`.

## Estrutura do frontend

`frontend/src/app` segue `core/`, `shared/` e `features/` (ver `frontend/AGENTS.md`). As features atuais são `portal`, `agendamento` (planta + painel + assistente), `agendamento-admin` (mesma planta e mesmo painel, com seleção múltipla de salas, durações acima de 2 h e busca de solicitante, sem assistente — rota protegida pelo `adminGuard`) e `reservas`. Os ambientes ficam em `frontend/src/environments`, com troca via `fileReplacements` na build de produção.

## Integração Microsoft aprovada para Salas

| Componente | Responsabilidade na integração |
|---|---|
| Microsoft Entra ID | Autenticar no tenant corporativo. O backend identifica a pessoa por `tid` e `oid` e verifica a App Role `ADMIN`. A TI atribui o papel às duas contas individuais. |
| Spring Boot | Manter a sessão OIDC na #202; em etapas posteriores, manter o acesso delegado ao Graph, aplicar regras por sala e perfil e traduzir o resultado do Exchange para o [contrato da API](contratos-api.md). |
| Exchange Online via Microsoft Graph | Manter reuniões e disponibilidade. O funcionário organiza no próprio calendário. A sala convidada como recurso aceita ou recusa segundo a política da caixa. |
| Angular | Consultar o backend para mostrar ocupação, perfil, resultado da solicitação e cancelamento. Outlook e Teams continuam como canais de reserva. |


### Ambientes e transição

O modo local continua como base de desenvolvimento; a #202 introduz o modo Entra conforme o [roteiro de autenticação](autenticacao-entra.md), sem integrar calendário. A [issue #203](https://github.com/FourScheduler/agendamento-salas/issues/203) introduz em dev e CI o backend apontado para um simulador HTTP do Graph, com identidades e caixas fictícias. A homologação de calendário usará o registro da aplicação no tenant, contas de teste e uma caixa de recurso liberada pela TI. Produção usará as caixas corporativas autorizadas após homologar login, conflito com o Outlook e cancelamento. Consulte o [roteiro por ambiente](fluxo-mockado.md).


Na [retirada do MySQL](https://github.com/FourScheduler/agendamento-salas/issues/209), cada consumidor de ID local passa a usar a identidade corporativa ou a referência do evento na caixa correta. As reservas de teste dispensam importação. A remoção do banco se aplica ao Agendamento de Salas. O projeto de Mesas tem escopo próprio.

### Decisões a validar

| Tema | Direção proposta | Quem valida e quando |
|---|---|---|
| Catálogo da planta | Relacionar cada sala ao SMTP de sua caixa e manter capacidade e restrições. Escolher configuração versionada ou catálogo corporativo e definir como atualizar. | Facilities e equipe de Salas, antes de integrar a planta. |
| Sessões e tokens | #202 define sessão backend em memória em uma instância, idle/absoluto de até 30 minutos limitado por exp, sem refresh, logout local e reinício para invalidar sessões. Definir store protegido e revogação antes de múltiplas instâncias. | Backend valida o contrato; TI de identidade/operação valida ambiente, credenciais e futura topologia antes de escalar. |
| Histórico do assistente | Distinguir o contexto necessário à conversa ativa do histórico a reter. Definir prazo e destino. | Produto e TI, antes da retirada do MySQL. |
| Auditoria | Registrar identidade do operador, referência do evento, ação e resultado no serviço corporativo aprovado. Definir retenção e acesso. | TI de segurança e responsável pelo produto, antes do piloto administrativo. |
| Operação administrativa | Validar acesso à cópia do organizador e escopo de caixas para cancelamento de terceiros. A App Role rege a autorização no aplicativo. | TI de Exchange e responsáveis pelas duas contas, em homologação. |
| Múltiplas salas | Definir o tratamento de um aceite parcial e a ação oferecida ao organizador. | Produto e Facilities, antes de liberar reservas integradas com várias salas. |


O piloto medirá latência e limites antes de fixar atualização da planta ou adotar fila, notificações ou virtual threads. [Avaliação de desempenho](https://github.com/FourScheduler/agendamento-salas/issues/210).
