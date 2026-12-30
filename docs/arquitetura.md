# Arquitetura

## Estado atual

O Angular consulta a API Spring Boot. O backend autentica com Spring Security e JWT e usa MySQL para usuários, salas, reservas, conversas e logs. `SalaService` e `AgendamentoService` acessam os dados por portas de repositório. O assistente usa o Ollama local. Os testes com o perfil `test` usam H2. O servidor Node em `mock/` atende a demonstração de busca do frontend.

## Segurança

- Somente `POST /auth/login` é público; `GET /api/salas/disponiveis`, `GET /api/salas/ocupacoes` e `GET /api/salas/{id}` exigem token (`401` sem ele). Com login Microsoft, essas rotas consultam o Graph via `CalendarProvider` (`CacheAgendas`, 30 s) em vez do banco; `Solicitante` representa o usuário sem depender de `Usuario` local.
- `GET /api/usuarios`, `POST /api/usuarios` e `POST /api/salas/admin/criar` exigem perfil `ADMIN`.
- Qualquer outra rota (incluindo `/api/ollama/**` e `/api/agendamento/**`) exige token JWT válido.
- Sem token ou com token inválido a resposta é `401`; sem perfil adequado é `403`, ambos no modelo de erro padrão.
- O `JwtAuthenticationFilter` não autenta requisições com token inválido; a requisição segue a cadeia e cai no `401`.
- Recursos por usuário (conversas, reservas) são resolvidos pelo **token**, não pelo corpo da requisição: o backend compara o dono do recurso com o usuário autenticado e responde `403` em caso de acesso alheio.
- Após o login (e-mail e senha), o frontend busca o nome real do usuário em `GET /api/usuarios/me`; se falhar, mantém o e-mail digitado no login. O login pela topbar **permanece na página** em que o usuário está: quem direciona é o acesso do portal — com sessão, o clique em `Agendamento de Salas` abre `/agendamento` (`USER`) ou `/agendamento-admin` (`ADMIN`); sem sessão, o clique abre o próprio login e segue para a tela do perfil após autenticar (`AuthService.abrirLogin` e `destinoLogin`).
- **Login Microsoft (implementado, atrás de `ENTRA_ENABLED`):** `MicrosoftSsoConfig` registra uma cadeia `@Order(1)` só para `/oauth2/authorization/entra` e `/api/auth/sso/retorno/microsoft` (Redirect URI), com code + PKCE e validação do `tid`. `MicrosoftSsoController` guarda `tid` e `oid` na sessão HTTP por 60 s e devolve o navegador a `/login?microsoft=<status>`; `POST /api/auth/sso/sessao` troca a identidade pelo JWT da aplicação, uma vez, buscando o usuário por `microsoft_tenant_id` + `microsoft_object_id` (migration V9). Sem vínculo, `403`. No desenvolvimento, o proxy do Angular (`proxy.conf.json`, porta 4200) encaminha só essas rotas ao backend; a sessão e a Redirect URI usam o mesmo host. A verificação da App Role `ADMIN` e o Graph seguem planejados.
- **Token do Graph (spike, implementado):** o login Microsoft pede também `Calendars.ReadWrite` e `offline_access` (permissão **delegada**, concedida pela TI). O token de acesso e o refresh token ficam **no backend**, em `GraphTokenStore` (chave `tid:oid`), nunca no navegador nem no JWT da aplicação; `GraphCalendarClient` renova o token de acesso sozinho e, sem token ou com renovação recusada, lança `GraphSemAcessoException` (o usuário precisa entrar de novo). **Limitação:** o armazenamento é em memória — some ao reiniciar e não serve para mais de uma instância. Antes de produção, trocar por armazenamento compartilhado e criptografado.
- **Reservas pelo calendário (Parte 3, implementado):** com a sessão Microsoft, `AgendamentoController` delega a `ReservaMicrosoftService`, que cria, lista e cancela **eventos do Exchange** pela porta `CalendarProvider` (adaptador `GraphCalendarProvider`), sem tocar no banco. Um evento por reserva (salas como convidados `resource`), `transactionId` determinístico para idempotência, revalidação de disponibilidade na confirmação e leitura da resposta de cada sala (`accepted` → `CONFIRMADO`; sem resposta → `AGUARDANDO_CONFIRMACAO`; `declined` → evento apagado). `/api/agendamento/**` exige apenas autenticação; `/api/ollama/**` segue bloqueado para a identidade Microsoft até a Parte 4. Detalhes e limitações em `contratos-api.md`.
- **Endpoint de diagnóstico (temporário):**
 `GET /api/graph/diagnostico/disponibilidade`, para usuário autenticado (`ADMIN` ou `USER`) e só com
 `GRAPH_DIAGNOSTICO_ENABLED=true` (desligado por padrão). Existe apenas para validar de ponta a ponta o consentimento, o token, o `getSchedule` e a criação, leitura e cancelamento de um evento com a sala convidada (`/reserva`);
 deve ser removido quando o adaptador `CalendarProvider` assumir a consulta.

- As rotas de agendamento são protegidas por guards:
 `/agendamento` usa `authGuard` e `/agendamento-admin` usa `authGuard` + `adminGuard`; sem sessão o usuário volta ao `/portal`. O botão **Sair** limpa a sessão e também redireciona ao portal. Em `/minhas-reservas`, o botão de voltar segue o perfil (`ADMIN` → `/agendamento-admin`, `USER` → `/agendamento`).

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
| `dev` | padrão em `spring-boot:run`; SQL e logs de debug |
| `prod` | produção; logs reduzidos |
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
| Spring Boot | Manter a sessão e o acesso delegado ao Graph, aplicar regras por sala e perfil e traduzir o resultado do Exchange para o [contrato da API](contratos-api.md). |
| Exchange Online via Microsoft Graph | Manter reuniões e disponibilidade. O funcionário organiza no próprio calendário. A sala convidada como recurso aceita ou recusa segundo a política da caixa. |
| Angular | Consultar o backend para mostrar ocupação, perfil, resultado da solicitação e cancelamento. Outlook e Teams continuam como canais de reserva. |

### Ambientes e transição

Hoje os perfis acima executam a aplicação local. A [issue #203](https://github.com/FourScheduler/agendamento-salas/issues/203) introduz em dev e CI o backend apontado para um simulador HTTP do Graph, com identidades e caixas fictícias. Homologação usará o registro da aplicação no tenant, contas de teste e uma caixa de recurso liberada pela TI. Produção usará as caixas corporativas autorizadas após homologar login, conflito com o Outlook e cancelamento. Consulte o [roteiro por ambiente](fluxo-mockado.md).

Na [retirada do MySQL](https://github.com/FourScheduler/agendamento-salas/issues/209), cada consumidor de ID local passa a usar a identidade corporativa ou a referência do evento na caixa correta. As reservas de teste dispensam importação. A remoção do banco se aplica ao Agendamento de Salas. O projeto de Mesas tem escopo próprio.

### Decisões a validar

| Tema | Direção proposta | Quem valida e quando |
|---|---|---|
| Catálogo da planta | Relacionar cada sala ao SMTP de sua caixa e manter capacidade e restrições. Escolher configuração versionada ou catálogo corporativo e definir como atualizar. | Facilities e equipe de Salas, antes de integrar a planta. |
| Sessões e tokens | Administrar no backend, definir expiração, revogação e armazenamento protegido compatível com o número de instâncias. | Backend e TI de identidade, antes da homologação do SSO. |
| Histórico do assistente | Distinguir o contexto necessário à conversa ativa do histórico a reter. Definir prazo e destino. | Produto e TI, antes da retirada do MySQL. |
| Auditoria | Registrar identidade do operador, referência do evento, ação e resultado no serviço corporativo aprovado. Definir retenção e acesso. | TI de segurança e responsável pelo produto, antes do piloto administrativo. |
| Operação administrativa | Validar acesso à cópia do organizador e escopo de caixas para cancelamento de terceiros. A App Role rege a autorização no aplicativo. | TI de Exchange e responsáveis pelas duas contas, em homologação. |
| Múltiplas salas | Definir o tratamento de um aceite parcial e a ação oferecida ao organizador. | Produto e Facilities, antes de liberar reservas integradas com várias salas. |

O piloto medirá latência e limites antes de fixar atualização da planta ou adotar fila, notificações ou virtual threads. [Avaliação de desempenho](https://github.com/FourScheduler/agendamento-salas/issues/210).
