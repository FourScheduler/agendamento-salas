# Arquitetura

## Estado atual

O Angular consulta a API Spring Boot. A autenticação ocorre exclusivamente pelo Microsoft Entra ID; o backend emite JWT da aplicação. Disponibilidade e reservas usam Exchange via Graph, com catálogo de salas em `salas.yaml`; as conversas do assistente ficam na memória do backend. Não há banco relacional ou login por senha. O assistente usa o Ollama local. O servidor Node em `mock/` serve apenas à demonstração de busca do frontend.



## Segurança

- As rotas de início, retorno e troca de sessão do SSO Microsoft são públicas; `GET /api/salas/disponiveis`, `GET /api/salas/ocupacoes` e `GET /api/salas/{id}` exigem JWT (`401` sem ele). A disponibilidade vem do Graph via `CalendarProvider` (`CacheAgendas`, 30 s); `Solicitante` usa a identidade Microsoft.
- `GET /api/usuarios/me` retorna apenas o próprio perfil Microsoft. As rotas de cadastro/listagem de usuários e criação de salas foram removidas.

- Qualquer outra rota (incluindo `/api/ollama/**` e `/api/agendamento/**`) exige token JWT válido.
- Sem token ou com token inválido a resposta é `401`; sem perfil adequado é `403`, ambos no modelo de erro padrão.
- O `JwtAuthenticationFilter` não autenta requisições com token inválido; a requisição segue a cadeia e cai no `401`.
- Recursos por usuário (conversas, reservas) são resolvidos pelo **token**, não pelo corpo da requisição: o backend compara o dono do recurso com o usuário autenticado e responde `403` em caso de acesso alheio.
- Após o SSO, o frontend busca nome e perfil em `GET /api/usuarios/me`. O login pela topbar permanece na página atual; o acesso do portal abre `/agendamento` (`USER`) ou `/agendamento-admin` (`ADMIN`) conforme o perfil, pedindo login se não houver sessão.

- **Login Microsoft (atrás de `ENTRA_ENABLED`):** `MicrosoftSsoConfig` registra uma cadeia `@Order(1)` para `/oauth2/authorization/entra` e `/api/auth/sso/retorno/microsoft` (Redirect URI), com code + PKCE e validação do `tid`. `MicrosoftSsoController` guarda `tid` e `oid` na sessão HTTP por 60 s e devolve o navegador a `/login?microsoft=<status>`; `POST /api/auth/sso/sessao` troca a identidade pelo JWT da aplicação uma vez. A identidade `tid:oid` não depende de usuário pré-cadastrado; a App Role `ADMIN` define o perfil, sem herdar privilégios de cadastro local com o mesmo e-mail. No desenvolvimento, o proxy do Angular (`proxy.conf.json`, porta 4200) encaminha as rotas ao backend; a sessão e a Redirect URI usam o mesmo host.
- **Token do Graph:** o login Microsoft pede `Calendars.ReadWrite` e `offline_access` (permissão **delegada**, concedida pela TI). O token de acesso e o refresh token ficam **no backend**, em `GraphTokenStore` (chave `tid:oid`), nunca no navegador nem no JWT da aplicação; `GraphCalendarClient` renova o token de acesso sozinho e, sem token ou com renovação recusada, lança `GraphSemAcessoException` (o usuário precisa entrar de novo). O armazenamento pode ser em memória (padrão) ou em arquivos cifrados (ver abaixo).

- **Reservas pelo calendário (Parte 3, implementado):** com a sessão Microsoft, `AgendamentoController` delega a `ReservaMicrosoftService`, que cria, lista e cancela **eventos do Exchange** pela porta `CalendarProvider` (adaptador `GraphCalendarProvider`), sem tocar no banco. Um evento por reserva (salas como convidados `resource`), `transactionId` determinístico para idempotência, revalidação de disponibilidade na confirmação e leitura da resposta de cada sala (`accepted` → `CONFIRMADO`; sem resposta → `AGUARDANDO_CONFIRMACAO`; `declined` → evento apagado). `/api/agendamento/**` exige apenas autenticação; `/api/ollama/**` também aceita a identidade Microsoft (Parte 4). Detalhes e limitações em `contratos-api.md`.
- **Duração da sessão:** o JWT da aplicação tem duração fixa, sem renovação: `ADMIN` 8 h (`JWT_ADMIN_EXPIRATION_SECONDS`, padrão 28800) e `USER` 1 h (`JWT_EXPIRATION_SECONDS`, padrão 3600). Após expirar, a API responde `401` e o frontend abre o login. O `offline_access` é exclusivo do acesso ao calendário; não prorroga a sessão da aplicação.

- **Armazenamento do token do Graph (Parte 4, implementado):** `GraphTokenStore` é uma interface com duas implementações, escolhidas por `GRAPH_TOKEN_STORE`: `memoria` (padrão; some ao reiniciar) e `arquivo` (`ArquivoCifradoGraphTokenStore`: um arquivo por usuário em `GRAPH_TOKEN_PASTA`, cifrado com AES-256-GCM usando a chave `GRAPH_TOKEN_CHAVE`, 32 bytes em Base64; validade de `GRAPH_TOKEN_VALIDADE_DIAS`, padrão 90, contada da última gravação). Arquivo adulterado, chave errada ou vencido é tratado como "sem token" e o usuário entra de novo. Para várias instâncias, a pasta precisa ser compartilhada; Redis ou cofre da TI podem substituir a implementação sem mudar o restante.
- **Conversa do assistente:** fica só na memória (`ConversasEmMemoria`), sem banco. O id é sorteado (`SecureRandom`), o dono é `tid:oid` (Microsoft) e somente ele continua a conversa (`403` para outra pessoa). Validade de `ASSISTENTE_CONVERSA_MINUTOS` (padrão 30), renovada a cada uso; vencida ou após reiniciar, responde `404`. Com mais de uma instância, é preciso afinidade de sessão ou armazenamento compartilhado.



- As rotas de agendamento são protegidas por guards:
 `/agendamento` usa `authGuard` e `/agendamento-admin` usa `authGuard` + `adminGuard`; sem sessão o usuário volta ao `/portal`. O botão **Sair** limpa a sessão e também redireciona ao portal. Em `/minhas-reservas`, o botão de voltar segue o perfil (`ADMIN` → `/agendamento-admin`, `USER` → `/agendamento`).

## Estrutura do backend

`backend/src/main/java/br/com/foursys/agendamento_salas` é organizado por responsabilidade:

| Pacote | Responsabilidade |
|---|---|
| `controller` | HTTP, sem regra de negócio |
| `service` | regras de negócio |
| `domain` | estado transitório das conversas |
| `port`, `integration` | contrato do calendário e adaptadores Graph/Ollama |

| `dto` | payloads de entrada e saída das APIs |
| `exception` | exceções de negócio e `GlobalExceptionHandler` |

| `config`, `security` | configuração e segurança |

Erros seguem o modelo padrão de `docs/contratos-api.md`.

## Profiles

| Profile | Uso |
|---|---|
| `dev` | desenvolvimento; logs de debug |
| `prod` | produção; logs reduzidos |
| `test` | testes automatizados sem banco de dados |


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

A retirada do MySQL no Agendamento de Salas substituiu IDs locais pela identidade `tid:oid` e pela referência opaca do evento Exchange; reservas de teste não são importadas. O projeto de Mesas tem escopo próprio.


### Decisões a validar

| Tema | Direção proposta | Quem valida e quando |
|---|---|---|
| Catálogo da planta | Relacionar cada sala ao SMTP de sua caixa e manter capacidade e restrições. Escolher configuração versionada ou catálogo corporativo e definir como atualizar. | Facilities e equipe de Salas, antes de integrar a planta. |
| Sessões e tokens | Sessão fixa por perfil e arquivos cifrados implementados; validar a frequência de login exigida pela TI, a chave, o armazenamento compartilhado e a revogação. | Backend e TI de identidade, antes da homologação do SSO. |
| Histórico do assistente | Conversas ativas em memória, vencendo após 30 min sem uso; definir se é preciso reter histórico além da conversa ativa. | Produto e TI, antes da retirada do MySQL. |

| Auditoria | Registrar identidade do operador, referência do evento, ação e resultado no serviço corporativo aprovado. Definir retenção e acesso. | TI de segurança e responsável pelo produto, antes do piloto administrativo. |
| Operação administrativa | Validar acesso à cópia do organizador e escopo de caixas para cancelamento de terceiros. A App Role rege a autorização no aplicativo. | TI de Exchange e responsáveis pelas duas contas, em homologação. |
| Múltiplas salas | Definir o tratamento de um aceite parcial e a ação oferecida ao organizador. | Produto e Facilities, antes de liberar reservas integradas com várias salas. |

O piloto medirá latência e limites antes de fixar atualização da planta ou adotar fila, notificações ou virtual threads. [Avaliação de desempenho](https://github.com/FourScheduler/agendamento-salas/issues/210).
