# Contratos de API e de integração

Os endpoints indicados como implementados descrevem a API local. A seção `CalendarProvider` descreve o contrato planejado para a integração Microsoft.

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
| 409 | Conflito de negócio (ex.: e-mail já cadastrado, horário ocupado) |
| 500 | Erro interno inesperado (mensagem genérica, sem detalhes técnicos) |
| 503 | Serviço de interpretação de IA indisponível |

## Autenticação e perfil

### POST /auth/login — implementado

Body `{ "email": "...", "password": "..." }`. Resposta `200` com o token JWT como texto puro (`text/plain`); credenciais erradas respondem `401` com `"E-mail ou senha inválidos."`. É o login usado pelo modal da topbar (único caminho de autenticação) e o acesso dos administradores.

### Login Microsoft (Entra ID) — implementado, exige `ENTRA_ENABLED=true`

Fluxo authorization code + PKCE, tratado pelo Spring Security. O navegador deve usar o host do frontend (`http://localhost:4200` no desenvolvimento; o proxy encaminha ao backend).

| Endpoint | Função |
| --- | --- |
| `GET /oauth2/authorization/entra` | Início: redireciona ao Entra ID (`redirect_uri` fixo em `ENTRA_REDIRECT_URI`). |
| `GET /api/auth/sso/retorno/microsoft` | Redirect URI (tipo Web). Valida `state`, código, PKCE e o `tid` do tenant; guarda `tid` e `oid` na sessão HTTP por 60 s e responde `303` para `/login?microsoft=<status>`. |
| `POST /api/auth/sso/sessao` | Corpo JSON `{}`. Troca a identidade da sessão pelo JWT da aplicação (`text/plain`, `Cache-Control: no-store`), uma única vez. |

Valores de `<status>`: `sucesso`, `cancelado`, `falha` e `indisponivel` (integração desligada). Na troca: `401` sem sessão pendente ou já usada/expirada; `403` quando `tid` e `oid` não estão vinculados a um usuário (o e-mail não substitui o vínculo). O JWT emitido é o mesmo de `POST /auth/login`, e o perfil continua vindo de `GET /api/usuarios/me`.

### GET /api/usuarios/me — implementado


Exige `Authorization: Bearer <token>`. Devolve o perfil do próprio usuário autenticado (o dono vem do token, não do corpo):

```json
{ "id": 3, "email": "usuario@teste.com", "nome": "Usuario Teste", "perfilUsuario": "USER" }
```

Consumido pelo frontend logo após o login (e-mail e senha) para exibir o nome real e o perfil (`perfilUsuario`); em caso de falha o login segue com o e-mail digitado, sem perfil de admin.

### GET /api/usuarios — implementado

Exige `Authorization: Bearer <token>` de um usuário com perfil `ADMIN` (sem sessão responde `401`; com perfil `USER` responde `403`). Lista os usuários cadastrados, ordenados por nome, para a tela de agendamento administrativo escolher o solicitante da reserva. A resposta não expõe senhas:

```json
[
  { "id": 1, "email": "admin@teste.com", "nome": "Administrador Principal", "perfilUsuario": "ADMIN" },
  { "id": 3, "email": "usuario@teste.com", "nome": "Usuario Teste Um", "perfilUsuario": "USER" }
]
```

## Endpoints

### GET /api/salas/disponiveis — implementado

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

Salas com capacidade inferior a `pessoas` são filtradas; a Arena (id 9) vem com `capacidade: null` — é de eventos e não limita as pessoas. Arena e Reunião Diretoria (id 10, capacidade 4) são marcadas com `restrito: true` por serem de reserva exclusiva do perfil `ADMIN`. A resposta pode ser uma lista vazia.

### GET /api/salas/ocupacoes — implementado

Lista as janelas ocupadas por reservas confirmadas de uma data. A planta do agendamento usa a lista para indicar, em cada sala ocupada, o próximo horário em que ela fica livre. É pública, como `/api/salas/disponiveis`, e não expõe solicitante nem título da reserva.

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

Entram apenas reservas com status `CONFIRMADO`, o mesmo critério da busca de salas livres. O cálculo da folga (duração pedida e término dentro do mesmo dia) fica no frontend, junto das regras já usadas pela busca. Enquanto a resposta não chega, a dica mostra a sala ocupada sem sugerir horário.

### GET /api/agendamento/busca/filtro — implementado

Lista agendamentos com filtros opcionais na **query string** (navegadores não enviam corpo em GET). Exige header `Authorization: Bearer <token>` (obtido em `POST /auth/login`); sem token a resposta é `401`.

| Parâmetro | Obrigatório | Observação |
|---|---|---|
| `dataInicio` | não | data ISO (`yyyy-MM-dd`); reserva com `dataAgendamento >= dataInicio` |
| `dataFinal` | não | data ISO; reserva com `dataAgendamento <= dataFinal` |
| `statusAgendamento` | não | um valor do enum, ex.: `CONFIRMADO` |
| `todosUsuarios` | não (padrão `false`) | `false` lista **somente as reservas do usuário do token**; `true` lista de todos (somente `ADMIN`) |

Exemplo: `GET /api/agendamento/busca/filtro?todosUsuarios=false&dataInicio=2026-10-01`

Existe também `GET /api/agendamento/busca?todosUsuarios=false`, sem os filtros de data/status, com o mesmo comportamento de posse.

Consumido pela página `/minhas-reservas` do frontend, sempre com `todosUsuarios: false`.

Resposta `200` (lista pode ser vazia):

```json
[
  {
    "salaId": { "id": 1, "nome": "Sala Focus", "capacidade": 2, "localizacao": "Tamboré", "disponivel": true },
    "dataAgendamento": "2026-10-20",
    "dataCriacao": "2026-10-14T10:15:00",
    "horaInicio": "09:00:00",
    "horaFim": "10:00:00",
    "qntdPessoas": 2,
    "titulo": "Reunião de alinhamento",
    "usuarioIdSolicitante": null,
    "status": "CONFIRMADO"
  }
]
```

### POST /api/agendamento — implementado

Exige autenticação. Request (`CriarAgendamentoRequest`, com Bean Validation nos campos obrigatórios):

```json
{
  "salaId": [{ "id": 2 }],
  "data": "2026-10-20",
  "horaInicio": "14:00",
  "horaFim": "15:00",
  "qntdPessoas": 4,
  "titulo": "Reunião de planejamento"
}
```

O campo opcional `usuarioIdSolicitante` (`{"id": 3}`) cria a reserva em nome de outro usuário cadastrado; somente `ADMIN` pode informá-lo (um usuário comum recebe `403`). Quando ausente ou nulo, o solicitante é o próprio usuário autenticado. A reserva fica com o solicitante como **dono** (`usuarioId`), então ela aparece nos *Minhas reservas* do solicitante (`GET /api/agendamento/busca` filtra por esse dono) e não nos do administrador; o log de auditoria registra quem fez o registro. A tela de agendamento administrativo usa `GET /api/usuarios` para buscar o solicitante da reserva digitando nome ou e-mail.

Salas com `restrito: true` (Arena e Reunião Diretoria) só podem ser reservadas por perfil `ADMIN`; um usuário comum recebe `403`. Salas sem capacidade (`capacidade: null`) não limitam a quantidade de pessoas.

Cada sala gera uma reserva independente, vinculada ao mesmo usuário, horário e título. Para uma reunião integrada, a capacidade é a soma das capacidades das salas selecionadas (salas sem capacidade não participam da soma e não limitam as pessoas); a confirmação é atômica: se uma sala for inválida, indisponível ou tiver conflito, nenhuma reserva é criada. Salas repetidas e lista vazia são rejeitadas. A resposta conserva os campos da reserva principal por compatibilidade e inclui todos os registros criados:

```json
{
  "id": 42,
  "sala": { "id": 2, "nome": "Sala 02", "capacidade": 4, "localizacao": "Tamboré", "disponivel": true },
  "inicio": "14:00",
  "fim": "15:00",
  "status": "CONFIRMADO",
  "solicitante": null,
  "agendamentos": [
    { "id": 42, "sala": { "id": 2, "nome": "Sala 02", "capacidade": 4, "localizacao": "Tamboré", "disponivel": true } }
  ]
}
```

Validações: todas as salas existem e estão disponíveis, capacidade total suficiente, data não passada, quantidade de pessoas ≥ 1 e ausência de conflito em cada sala. A criação usa lock pessimista nas salas em ordem crescente de ID para evitar double booking e reduzir deadlocks; o solicitante vem do usuário autenticado. O log de auditoria é gravado individualmente para cada reserva criada.

### DELETE /api/agendamento/cancelar/{id} — implementado

Exige autenticação. Cancela a reserva e responde `200` sem corpo. O dono vem do token, não do corpo: dono ou `ADMIN` cancela; usuário sem relação com a reserva responde `403` e id inexistente responde `404`. A reserva passa para `CANCELADO` com `dataCancelamento` preenchida e o cancelamento gera registro de log.

Consumido pelo botão **Cancelar reserva** de `/minhas-reservas`, que só aparece para reserva futura `CONFIRMADO` e pede confirmação em duas etapas antes de enviar o `DELETE`.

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

O backend verifica a identidade da sessão, o perfil e o acesso à caixa. A operação delegada do funcionário usa `Calendars.ReadWrite`. Cancelar pelo painel como terceiro requer autorização sobre a caixa do organizador validada pela TI. Documentar os DTOs e códigos HTTP da API em cada entrega, incluindo a diferença entre erro de acesso e falha temporária do provedor.

## Assistente de IA — Ollama (integrado ao produto)

O backend contém o cliente do Ollama (`integration`/`OllamaService`) e o orquestrador de conversa (`/api/agendamento/conversas/**`), e o assistente do agendamento os usa de verdade. Todos os endpoints exigem token JWT; conversas e ações são resolvidas pelo dono do token (tentar acessar conversa de outro usuário responde `403`).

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

- `estado` percorre `RECEBENDO_SOLICITACAO` → `AGUARDANDO_INFORMACAO` (falta dado, ex.: horário de término) → `AGUARDANDO_ESCOLHA` (mostra `sugestoes`) → `AGUARDANDO_CONFIRMACAO` → `CONFIRMADO`.
- `data`, `horaInicio`, `horaFim` e `qntdPessoas` podem vir `null` conforme o que já foi interpretado; o front os usa para sincronizar o painel de resumo com o chat.
- Falha na interpretação (Ollama indisponível) responde `503` com mensagem amigável; timeout, retry controlado e tratamento de indisponibilidade são obrigatórios.
- O modelo roda no Ollama local (`ollama.url`/`ollama.model` no `application.yaml`); credenciais e chaves ficam somente no backend, em variáveis de ambiente.
- O Angular conversa apenas com o Spring Boot; nunca com o modelo diretamente.

## Regras gerais

1. O frontend chama somente endpoints do Spring Boot.
2. Use o provedor simulado nos testes de integração e a caixa de recurso autorizada em homologação.
3. Contratos novos devem ser documentados aqui antes da implementação.
