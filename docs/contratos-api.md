# Contratos de API e de integração

Esta API exige autenticação Microsoft; reservas e disponibilidade utilizam Exchange via Graph. `CalendarProvider` abstrai a integração com o calendário.


## Modelo de erro padrão

Toda resposta de erro da API usa o mesmo formato, definido por `dto/response/ErrorResponse` e aplicado por `exception/GlobalExceptionHandler` (inclusive nos handlers de segurança):

```json
{
  "status": 400,
  "message": "A data não pode estar no passado.",
  "timestamp": "2026-10-14T22:30:00"
}
```

| Status | Quando ocorre |
|---|---|
| 400 | Validação de negócio ou Bean Validation reprovada |
| 401 | Token ausente ou inválido (inclui tentativa de acesso sem sessão) |
| 403 | Usuário autenticado sem permissão (perfil ou dono do recurso) |
| 404 | Recurso ou rota inexistente |
| 409 | Conflito de negócio (ex.: horário ocupado ou acesso ao Graph expirado) |

| 500 | Erro interno inesperado (mensagem genérica, sem detalhes técnicos) |
| 503 | Serviço de interpretação de IA indisponível |

## Autenticação e perfil



### Login Microsoft (Entra ID) — implementado, exige `ENTRA_ENABLED=true`

Fluxo authorization code + PKCE, tratado pelo Spring Security. O navegador deve usar o host do frontend (`http://localhost:4200` no desenvolvimento; o proxy encaminha ao backend).

| Endpoint | Função |
| --- | --- |
| `GET /oauth2/authorization/entra` | Início: redireciona ao Entra ID (`redirect_uri` fixo em `ENTRA_REDIRECT_URI`). |
| `GET /api/auth/sso/retorno/microsoft` | Redirect URI (tipo Web). Valida `state`, código, PKCE e o `tid` do tenant; guarda `tid` e `oid` na sessão HTTP por 60 s e responde `303` para `/login?microsoft=<status>`. |
| `POST /api/auth/sso/sessao` | Corpo JSON `{}`. Troca a identidade da sessão pelo JWT da aplicação (`text/plain`, `Cache-Control: no-store`), uma única vez. |

Valores de `<status>`: `sucesso`, `cancelado`, `falha` e `indisponivel` (integração desligada). Na troca: `401` sem sessão pendente, já usada ou expirada. O JWT identifica `tid:oid`, sem cadastro local; a App Role `ADMIN` determina o perfil consultado em `GET /api/usuarios/me`.


**Escopos pedidos ao Entra:** `openid profile Calendars.ReadWrite User.ReadBasic.All offline_access`. O token do Graph fica guardado no backend (por `tid:oid`) e não é exposto à API. Quem entrou antes da concessão de `User.ReadBasic.All` deve iniciar uma nova sessão Microsoft para atualizar os escopos.






### GET /api/usuarios/me — implementado


Exige `Authorization: Bearer <token>`. Devolve o perfil do próprio usuário autenticado (o dono vem do token, não do corpo):

```json
{ "id": null, "email": "usuario@foursys.com.br", "nome": "Usuário Teste", "perfilUsuario": "USER" }

```

Consumido pelo frontend após o SSO. `id` é nulo porque não existe usuário local; nome, e-mail e perfil vêm da identidade Microsoft autenticada.


## Endpoints

### GET /api/salas/disponiveis — implementado

Exige header `Authorization: Bearer <token>`; sem token a resposta é `401`.

Busca salas compatíveis com a necessidade. Os filtros vão na **query string** (navegadores não enviam corpo em GET):

| Parâmetro | Obrigatório | Formato |
|---|---|---|
| `data` | sim | data ISO (`yyyy-MM-dd`), não pode estar no passado |
| `horaInicio` | sim | horário ISO (`HH:mm`) |
| `horaFim` | não* | horário ISO, posterior ao inicial |
| `qntdPessoas` | sim | `Integer >= 1` |

\* `horaFim` é obrigatório na prática: sem ele o backend responde `400` pedindo o horário final.

A duração é representada pelo intervalo entre `horaInicio` e `horaFim`, sem alterar o contrato.
O painel oferece 15, 30, 45, 60, 75, 90, 105 e 120 minutos para USER e ADMIN. USER não pode ultrapassar
120 minutos; ADMIN mantém intervalos maiores, com término dentro do mesmo dia. A criação
da reserva aplica as mesmas regras de duração.

Exemplo: `GET /api/salas/disponiveis?data=2026-10-20&horaInicio=14:00&horaFim=15:00&qntdPessoas=4`

Resposta `200`:

```json
[
  {
    "id": 4,
    "nome": "Sala Focus",
    "disponivel": true,
    "capacidade": 2,
    "localizacao": "Tamboré",
    "restrito": false
  }
]
```

Salas com capacidade inferior a `pessoas` são filtradas; sala com `capacidade: null` não limita as pessoas. A Reunião Diretoria (id 10, capacidade 4) é marcada com `restrito: true` por ser de reserva exclusiva do perfil `ADMIN`. A Arena (id 9) não é reservável por ninguém e não consta do catálogo (no login Microsoft nunca é devolvida).

 A resposta pode ser uma lista vazia.

**Graph/Exchange:** a disponibilidade vem do calendário das salas (`getSchedule` com o token delegado do usuário), consultando as caixas do catálogo (`salas.yaml`) em lote. Só entram salas livres; ocupada, provisória, fora do escritório, sem resposta ou `INDETERMINADA` nunca contam como livres. O cache dura 30 s por janela (`app.salas.cache-segundos`) e é invalidado ao criar ou cancelar. Sem token Graph: `409` (entrar novamente); Graph indisponível: `503`.


### GET /api/salas/ocupacoes — implementado

Lista as janelas ocupadas por reservas confirmadas de uma data. A planta do agendamento usa a lista para indicar, em cada sala ocupada, o próximo horário em que ela fica livre. Exige token, como `/api/salas/disponiveis`, e não expõe solicitante nem título da reserva.

| Parâmetro | Obrigatório | Formato |
|---|---|---|
| `data` | sim | data ISO (`yyyy-MM-dd`), não pode estar no passado |

Exemplo: `GET /api/salas/ocupacoes?data=2026-10-20`

Resposta `200` (lista pode ser vazia):

```json
[
  { "salaId": 2, "horaInicio": "14:00:00", "horaFim": "15:00:00" }
]
```

As horas chegam como `HH:mm:ss`, igual às outras respostas da API (ex.: `AgendamentoResponse`); o frontend usa os 5 primeiros caracteres para exibir e comparar horários.

Entram apenas reservas com status `CONFIRMADO`, o mesmo critério da busca de salas livres. No login Microsoft, as janelas vêm do Graph (intervalo de 30 min); sala com resposta indeterminada ou ausente aparece ocupada o dia todo. O cálculo da folga (duração pedida e término dentro do mesmo dia) fica no frontend, junto das regras já usadas pela busca. Enquanto a resposta não chega, a dica mostra a sala ocupada sem sugerir horário.

### GET /api/agendamento/busca/filtro — implementado

Lista agendamentos com filtros opcionais na **query string** (navegadores não enviam corpo em GET). Exige `Authorization: Bearer <token>` obtido pelo SSO Microsoft; sem token responde `401`.


| Parâmetro | Obrigatório | Observação |
|---|---|---|
| `dataInicio` | não | data ISO (`yyyy-MM-dd`); reserva com `dataAgendamento >= dataInicio` |
| `dataFinal` | não | data ISO; reserva com `dataAgendamento <= dataFinal` |
| `statusAgendamento` | não | um valor do enum, ex.: `CONFIRMADO` |
| `todosUsuarios` | não (padrão `false`) | Apenas `false` é suportado: lista as reservas do usuário autenticado. `true` retorna `403` para `USER` ou `400` para `ADMIN`. |


Exemplo: `GET /api/agendamento/busca/filtro?todosUsuarios=false&dataInicio=2026-10-01`

Existe também `GET /api/agendamento/busca?todosUsuarios=false`, sem os filtros de data/status, com o mesmo comportamento de posse.

Consumido pela página `/minhas-reservas` do frontend, sempre com `todosUsuarios: false`.

Resposta `200` (lista pode ser vazia):

```json
[
  {
    "id": "evento-opaco-do-exchange",
    "salaId": { "id": 1, "nome": "Sala Focus", "capacidade": 2, "localizacao": "Tamboré", "disponivel": true },

    "dataAgendamento": "2026-10-20",
    "dataCriacao": "2026-10-14T10:15:00",
    "horaInicio": "09:00:00",
    "horaFim": "10:00:00",
    "qntdPessoas": null,
    "titulo": "Reunião de alinhamento",
    "usuarioIdSolicitante": { "id": null, "email": "usuario@foursys.com.br", "nome": "Usuário Teste", "perfilUsuario": "USER" },

    "status": "CONFIRMADO"
  }
]
```

### GET /api/agendamento/participantes — implementado

Exige JWT da aplicação. `termo` é obrigatório (2 a 80 caracteres); exemplo: `GET /api/agendamento/participantes?termo=ana`. Retorna até 15 perfis básicos do diretório Microsoft usando o token delegado do usuário, pesquisando nome de exibição ou e-mail. Não expõe o token ao navegador. Resposta `200` (pode ser `[]`):

```json
[{ "id": "id-microsoft", "nome": "Ana Silva", "email": "ana@foursys.com.br" }]
```

Entrada inválida responde `400`; ausência de acesso ao Graph responde `409` e indisponibilidade responde `503`.

### POST /api/agendamento — implementado


Exige autenticação. Request (`CriarAgendamentoRequest`, com Bean Validation nos campos obrigatórios):

```json
{
  "salaId": [{ "id": 2 }],
  "data": "2026-10-20",
  "horaInicio": "14:00",
  "horaFim": "15:00",
  "qntdPessoas": 4,
  "titulo": "Reunião de planejamento",
  "participantes": ["ana@foursys.com.br"]

}
```

O solicitante é sempre o próprio usuário Microsoft autenticado. `usuarioIdSolicitante` não é suportado (`403` para `USER`, `400` para `ADMIN`); não há cadastro local de usuários. A reserva aparece em *Minhas reservas* do organizador. `titulo` é opcional (sem conteúdo usa "Reserva de sala"). `participantes` é uma lista opcional de até 30 endereços: duplicatas são removidas; organizador e salas da reserva não podem entrar nessa lista. Os participantes entram no evento como convidados obrigatórios, sem alterar `qntdPessoas` nem a verificação de capacidade.



Salas com `restrito: true` (Reunião Diretoria) só podem
 ser reservadas por perfil `ADMIN`; um usuário comum recebe `403`. Salas sem capacidade (`capacidade: null`) não limitam a quantidade de pessoas.

A API revalida a disponibilidade de todas as salas antes de criar um único evento Exchange, convidando as salas como recursos. Salas repetidas ou lista vazia são rejeitadas; a capacidade combinada deve ser suficiente. O identificador retornado é o ID opaco do evento, não um número. O backend registra identidade e referência do evento nos logs de criação.


### DELETE /api/agendamento/cancelar/{id} — implementado

Exige autenticação. Apaga o evento Exchange organizado pelo próprio usuário e responde `200` sem corpo; evento sem sala do catálogo retorna `404` e falta de permissão no calendário, `403`. O backend registra identidade e referência do evento no log de cancelamento.


Consumido pelo botão **Cancelar reserva** de `/minhas-reservas`, que só aparece para reserva futura `CONFIRMADO` e pede confirmação em duas etapas antes de enviar o `DELETE`.

### Semântica das reservas Exchange

`GET /api/agendamento/busca`, `GET /api/agendamento/busca/filtro`, `POST /api/agendamento` e `DELETE /api/agendamento/cancelar/{id}` usam exclusivamente o calendário Exchange com token delegado do usuário, sem banco de dados:


- `id` é um **texto opaco** (o id do evento no Exchange), nunca um número. O frontend não o exibe e o devolve como está em `DELETE /api/agendamento/cancelar/{id}`.
- **Um evento por reserva**, mesmo com várias salas: cada sala entra como convidado do tipo recurso e todas as salas da reserva compartilham o mesmo `id`. Cancelar apaga o evento inteiro.
- `status` novo na prática: `AGUARDANDO_CONFIRMACAO`, quando a sala ainda não respondeu ao convite (o Exchange aceita automaticamente, mas a resposta pode demorar). Todas as salas `accepted` → `CONFIRMADO`. Sala que recusa (`declined`) → o evento é apagado e a API responde `400` (sala indisponível). Na listagem, evento cancelado ou recusado aparece como `CANCELADO`.
- **Idempotência:** o `transactionId` do evento é derivado de usuário, salas, início e fim; repetir o mesmo pedido devolve a reserva existente em vez de duplicar.
- **Disponibilidade:** antes de criar, a API consulta `getSchedule` de novo; sala ocupada responde `400` (sala indisponível). Regras de negócio (data, antecedência, duração máxima de 2 h para `USER`, sala restrita só para `ADMIN`) continuam valendo.
- `qntdPessoas` vem `null` na listagem (o Exchange não guarda esse dado) e `usuarioIdSolicitante` é o próprio usuário (sem `id`).
- Listagem sem datas: de 30 dias atrás até 180 dias à frente, ordenada por data, hora de início e sala.
- **Limitações desta fase:** `usuarioIdSolicitante` no `POST` (reservar em nome de outra pessoa) não é suportado (`403` para `USER`, `400` para `ADMIN`); `todosUsuarios=true` também não (`403` para `USER`, `400` para `ADMIN`), porque só se enxerga a própria agenda. Cancelar só apaga eventos que tenham uma sala do catálogo como convidada; evento sem relação responde `404`, sem permissão no calendário responde `403`.
- Ajustes: `app.reservas.tentativas-resposta` (padrão 5) e `app.reservas.espera-resposta-ms` (padrão 1000) definem quanto a API espera a resposta das salas antes de devolver `AGUARDANDO_CONFIRMACAO`.

### Interpretação em linguagem natural - previsto (#19)


Entrada do tipo `{"solicitacao": "Quero uma sala amanhã às 14h para 8 pessoas"}` convertida na estrutura `AgendamentoIntent`:

| Campo | Observação |
|---|---|
| `data` | pode ser nulo |
| `horarioInicial` | pode ser nulo |
| `horarioFinal` | pode ser nulo |
| `duracao` | pode ser nula |
| `quantidadePessoas` | pode ser nula |
| `localizacao` | pode ser nula |
| `recursos` | pode ser nulo |
| `objetivo` | pode ser nulo |

Campos não informados permanecem nulos e nunca são inventados; solicitações incompletas geram pergunta de complementação. Contrato exato da requisição HTTP: **A definir** (#19).

## Integração de calendário - `CalendarProvider` (#17)

Contrato planejado para a porta de calendário do backend. A #17 propôs a abstração. O provedor de produção aprovado é Microsoft Graph com Exchange Online. O mesmo contrato orienta o simulador HTTP de desenvolvimento.

| Operação | Entrada, resultado e comportamento esperado |
|---|---|
| Consultar disponibilidade | Janela do dia, fuso e caixas de recurso. Consultar `getSchedule` em grupos de até 20, aplicar cache curto por janela e escopo e distinguir recurso livre, ocupado e indeterminado. Em `429`, respeitar `Retry-After`. |

| Criar | Consultar novamente a sala, criar evento no calendário do organizador com a sala como `resource` e devolver uma referência que identifique o evento e a caixa. Uma repetição da mesma tentativa usa o mesmo `transactionId`. |
| Acompanhar | O `201 Created` do Graph indica evento criado. A API acompanha a resposta de cada sala e informa ao Angular pendência, aceite ou recusa. Uma falha de leitura mantém o resultado incerto até nova consulta. |
| Consultar e cancelar | Minhas reservas lista eventos das salas gerenciadas no calendário do funcionário. Identificar a cópia do organizador e a ocorrência ou série solicitada. Após o pedido de cancelamento, atualizar a disponibilidade pelo Exchange. |

**Implementação (Parte 1):** a porta é `port/out/CalendarProvider` e o adaptador é `integration/graph/GraphCalendarProvider`. Cada caixa volta como `LIVRE`, `OCUPADA` (compromisso `busy`, `tentative` ou `oof`) ou `INDETERMINADA` (erro do Graph ou caixa ausente na resposta; nunca é tratada como livre). Falhas do Graph: `401` vira `GraphSemAcessoException` (API `409`, entrar de novo); `429` espera o `Retry-After` (no máximo `app.graph.max-retry-after-seconds`, padrão 10 s; sem cabeçalho, 1 s), tenta uma vez mais e, persistindo, vira `GraphIndisponivelException` (API `503` com `Retry-After`); timeout de conexão (`app.graph.connect-timeout-ms`) ou de leitura (`app.graph.read-timeout-ms`) também vira `503`; `403` e `404` seguem como erro do Graph para quem chamou decidir.

**Catálogo de salas:** `src/main/resources/salas.yaml` (importado em `application.yaml`) liga cada sala (id, nome, capacidade, localização, restrita) à sua caixa no Exchange e é lido por `service/CatalogoSalas`. Na subida são validados ids únicos e e-mails válidos e sem repetição; sala sem e-mail

 fica indisponível sem impedir a aplicação de subir.

O backend verifica a identidade da sessão, o perfil e o acesso à caixa. A operação delegada do funcionário usa `Calendars.ReadWrite` e permite cancelar apenas eventos do próprio organizador que incluam sala do catálogo.


## Assistente de IA — Ollama (integrado ao produto)

O backend contém `OllamaService` e o orquestrador (`/api/agendamento/conversas/**`). Todos os endpoints exigem JWT Microsoft; o dono da conversa é `tid:oid`. Acesso por outra pessoa responde `403`. Conversas permanecem somente em memória e vencem após 30 minutos sem uso (`ASSISTENTE_CONVERSA_MINUTOS`); inexistente, vencida ou perdida após reiniciar responde `404`. Após criar uma reserva, a conversa é removida. `/api/ollama/{id}/interpretar` verifica o mesmo dono.



| Método | Propósito |
|---|---|
| `POST /api/agendamento/conversas` | Abre uma conversa nova → `201 {conversaId, status}` |
| `POST /api/agendamento/conversas/mensagens` | Interpreta a mensagem do usuário e devolve a etapa atual → `200 OrquestradorAgendamentoResponse` |
| `PATCH /api/agendamento/conversas/{id}/selecionar` | Registra a sala escolhida (`{salaId}`) → `200 OrquestradorAgendamentoResponse` |
| `POST /api/agendamento/conversas/{id}/confirmar` | Cria a reserva → `201 OrquestradorAgendamentoResponse` |

`OrquestradorAgendamentoResponse`:

```json
{
  "conversaId": 4,
  "estado": "AGUARDANDO_ESCOLHA",
  "mensagem": "Encontrei algumas salas disponíveis. Qual você prefere?",
  "sugestoes": [
    { "salaId": 2, "nome": "Sala 02", "capacidade": 4, "localizacao": "Tamboré" }
  ],
  "data": "2026-10-16",
  "horaInicio": "14:00:00",
  "horaFim": null,
  "qntdPessoas": 6
}
```

- `estado` percorre `RECEBENDO_SOLICITACAO` → `AGUARDANDO_INFORMACAO` → `AGUARDANDO_ESCOLHA` → `AGUARDANDO_CONFIRMACAO` → `CONFIRMADO` (ou permanece aguardando enquanto a caixa não responde). As sugestões consultam Exchange e a confirmação cria evento no calendário do funcionário. Se falhar, a conversa continua para nova tentativa.


- `data`, `horaInicio`, `horaFim` e `qntdPessoas` podem vir `null` conforme o que já foi interpretado; o front os usa para sincronizar o painel de resumo com o chat.
- Falha na interpretação (Ollama indisponível) responde `503` com mensagem amigável; timeout, retry controlado e tratamento de indisponibilidade são obrigatórios.
- O modelo roda no Ollama local (`ollama.url`/`ollama.model` no `application.yaml`); credenciais e chaves ficam somente no backend, em variáveis de ambiente.
- O Angular conversa apenas com o Spring Boot; nunca com o modelo diretamente.

## Regras gerais

1. O frontend chama somente endpoints do Spring Boot.
2. Use o provedor simulado nos testes de integração e a caixa de recurso autorizada em homologação.
3. Contratos novos devem ser documentados aqui antes da implementação.
