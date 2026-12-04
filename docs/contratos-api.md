# Contratos de API e de integração

Os endpoints indicados como implementados descrevem a API local. A seção de autenticação Entra registra a implementação local da issue #202, ainda sem homologação com o tenant corporativo.
 A seção `CalendarProvider` descreve o contrato planejado para a integração Microsoft.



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
| 401 | Token ou sessão ausente, inválida ou expirada (inclui tentativa de acesso sem sessão) |
| 403 | Usuário sem permissão (perfil/dono) ou falha de CSRF no modo Entra |
| 404 | Recurso ou rota inexistente |
| 409 | Conflito de negócio (ex.: e-mail já cadastrado, horário ocupado) |
| 500 | Erro interno inesperado (mensagem genérica, sem detalhes técnicos) |
| 503 | Serviço de interpretação de IA indisponível |


## Autenticação e perfil

A API tem dois modos, selecionados por `APP_AUTH_MODE`: `local` (padrão em dev) e `entra` (padrão no profile `prod`). Os endpoints locais abaixo continuam a descrever o modo `local`. Os contratos Entra têm implementação local, com **homologação corporativa pendente**, e não substituem esses comportamentos em `local`.
 Configuração, segurança e roteiro de homologação ficam em [Autenticação Entra](autenticacao-entra.md).

### Modo Entra — issue #202, homologação pendente


| Item | Contrato |
|---|---|
| `GET /auth/config` | Resposta pública `{ "mode": "local" }` ou `{ "mode": "entra" }`; informa o modo efetivo ao frontend. |
| `GET /auth/csrf` | Resposta `{ "token": "...", "headerName": "..." }` para mutações e logout autenticados por cookie. O cliente usa o `headerName` recebido. |
| `GET /oauth2/authorization/entra` | Navegação do browser que inicia o Authorization Code OIDC. Não é chamada JSON/AJAX. |
| `GET /login/oauth2/code/entra` | Callback OIDC tratado pelo Spring Security; configurado por `ENTRA_REDIRECT_URI`. |
| Retorno do login | Sucesso: `${APP_FRONTEND_URL}/portal?login=success`. Falha: `${APP_FRONTEND_URL}/portal?login=error`. O resultado deve ser confirmado em `GET /api/usuarios/me`. |
| `GET /api/usuarios/me` | Mantém o DTO do modelo atual, abaixo; em `entra` autentica por cookie de sessão, sem `Authorization`. |
| `POST /auth/logout` | Exige CSRF válido e invalida somente a sessão local; não encerra o SSO Microsoft. Responde `204`, sem corpo, e remove o cookie `JSESSIONID`. CSRF ausente ou incorreto responde `403`. |
| `POST /auth/login` | Desativado em `entra`; não autentica. Sem sessão, a recusa pode ser `401`; com sessão e CSRF válido, responde `403`. Falha de CSRF responde `403` antes da autorização. |

| Item | Contrato |
|---|---|
| Bearer legado | JWT local não autentica em `entra`; sem sessão válida, a API protegida responde `401`. |


Validação, claims e vínculo JIT: o backend usa Authorization Code OIDC single tenant com Spring Security (assinatura da Microsoft, issuer, audience, nonce, state e exp padrão). `tid` e `oid` são UUIDs obrigatórios; `acct` deve estar presente com valor `0` (member), e convidados ou ausência são recusados. Somente o array `roles` com `ADMIN` produz `perfilUsuario: "ADMIN"`. O JIT cria vínculo técnico em `usuarios` por `tenantId`/`objectId`, sem cadastro ou senha utilizável; e-mail corporativo não é identidade.

Sessão: cookie HttpOnly, SameSite=Lax e Secure em produção; idle de 30 minutos e limite absoluto no primeiro entre 30 minutos e o `exp` do ID token; sem refresh token nem `offline_access`. Os scopes são somente `openid profile email`; nenhuma chamada Graph pertence à #202. A sessão atual fica em memória, em uma instância; reiniciá-la invalida as sessões locais. Múltiplas instâncias dependem de store protegido a definir com a TI.

Requisições de navegador à API em `entra` usam o cookie `JSESSIONID` e CORS com a origem do frontend e credenciais. Em mutações, enviar o token CSRF no header `X-XSRF-TOKEN`, informado por `/auth/csrf`; falha de CSRF ou sessão ausente não aplica a operação. O callback OIDC inválido redireciona ao portal com `login=error`, sem corpo JSON de erro nem detalhes sensíveis. `GET /auth/logout` não encerra a sessão.


### POST /auth/login — implementado (modo local)

Disponível em `APP_AUTH_MODE=local`; em `entra` está desativado. Body `{ "email": "...", "password": "..." }`. Resposta `200` com o token JWT como texto puro (`text/plain`); credenciais erradas respondem `401` com `"E-mail ou senha inválidos."`. É o login do modal da topbar no modo local e o acesso local dos administradores.

### GET /api/usuarios/me — implementado

No modo `local`, exige `Authorization: Bearer <token>`; no modo `entra`, usa a sessão por cookie (issue #202, homologação pendente).
 Devolve o perfil do próprio usuário autenticado (o dono vem da credencial/sessão, não do corpo):


```json
{ "id": 3, "email": "usuario@teste.com", "nome": "Usuario Teste", "perfilUsuario": "USER" }
```

Consumido pelo frontend logo após o login para exibir o nome real e o perfil (`perfilUsuario`). No modo local, em caso de falha o login segue com o e-mail digitado, sem perfil de admin; em `entra`, a falha deve ser tratada como ausência de sessão confirmada.


### GET /api/usuarios — implementado

Exige credencial válida de um usuário com perfil `ADMIN`: bearer no modo local ou sessão por cookie no modo Entra (contrato #202; sem sessão responde `401`; com perfil `USER` responde `403`). Lista os usuários cadastrados, ordenados por nome, para a tela de agendamento administrativo escolher o solicitante da reserva. A resposta não expõe senhas:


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

Lista agendamentos com filtros opcionais na **query string** (navegadores não enviam corpo em GET). No modo local, exige `Authorization: Bearer <token>` obtido em `POST /auth/login`; no modo Entra (contrato #202), exige sessão por cookie. Sem autenticação válida, a resposta é `401`.


| Parâmetro | Obrigatório | Observação |
|---|---|---|
| `dataInicio` | não | data ISO (`yyyy-MM-dd`); reserva com `dataAgendamento >= dataInicio` |
| `dataFinal` | não | data ISO; reserva com `dataAgendamento <= dataFinal` |
| `statusAgendamento` | não | um valor do enum, ex.: `CONFIRMADO` |
| `todosUsuarios` | não (padrão `false`) | `false` lista **somente as reservas do usuário autenticado**; `true` lista de todos (somente `ADMIN`) |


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

Exige autenticação (bearer local ou sessão Entra; no modo Entra também exige CSRF). Cancela a reserva e responde `200` sem corpo. O dono vem do usuário autenticado, não do corpo: dono ou `ADMIN` cancela; usuário sem relação com a reserva responde `403` e id inexistente responde `404`. A reserva passa para `CANCELADO` com `dataCancelamento` preenchida e o cancelamento gera registro de log.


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

Esta seção trata de etapas posteriores; não há chamadas Graph nem scopes de calendário na #202.


Contrato planejado para a porta de calendário do backend. A #17 propôs a abstração. O provedor de produção aprovado é Microsoft Graph com Exchange Online. O mesmo contrato orienta o simulador HTTP de desenvolvimento.

| Operação | Entrada, resultado e comportamento esperado |
|---|---|
| Consultar disponibilidade | Janela do dia, fuso e caixas de recurso. Consultar `getSchedule` em grupos de até 20, aplicar cache curto por janela e escopo e distinguir recurso livre, ocupado e indeterminado. Em `429`, respeitar `Retry-After`. |
| Criar | Consultar novamente a sala, criar evento no calendário do organizador com a sala como `resource` e devolver uma referência que identifique o evento e a caixa. Uma repetição da mesma tentativa usa o mesmo `transactionId`. |
| Acompanhar | O `201 Created` do Graph indica evento criado. A API acompanha a resposta de cada sala e informa ao Angular pendência, aceite ou recusa. Uma falha de leitura mantém o resultado incerto até nova consulta. |
| Consultar e cancelar | Minhas reservas lista eventos das salas gerenciadas no calendário do funcionário. Identificar a cópia do organizador e a ocorrência ou série solicitada. Após o pedido de cancelamento, atualizar a disponibilidade pelo Exchange. |

O backend verifica a identidade da sessão, o perfil e o acesso à caixa. A operação delegada do funcionário usa `Calendars.ReadWrite`. Cancelar pelo painel como terceiro requer autorização sobre a caixa do organizador validada pela TI. Documentar os DTOs e códigos HTTP da API em cada entrega, incluindo a diferença entre erro de acesso e falha temporária do provedor.

## Assistente de IA — Ollama (integrado ao produto)

O backend contém o cliente do Ollama (`integration`/`OllamaService`) e o orquestrador de conversa (`/api/agendamento/conversas/**`), e o assistente do agendamento os usa de verdade. Todos os endpoints exigem autenticação: JWT no modo local ou sessão por cookie no modo Entra (contrato #202), com CSRF nas mutações em Entra. Conversas e ações são resolvidas pelo usuário autenticado (tentar acessar conversa de outro usuário responde `403`).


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
