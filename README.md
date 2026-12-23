# Agendamento de Salas

[![CI](https://github.com/LucasAbreu-94/agendamento-salas/actions/workflows/ci.yml/badge.svg)](https://github.com/LucasAbreu-94/agendamento-salas/actions/workflows/ci.yml)

Portal corporativo para consultar e reservar salas. Hoje o backend grava as reservas no MySQL. A etapa aprovada de integração usa o Entra ID para login e o Exchange Online como fonte de disponibilidade e reuniões.

## Estado atual

- Planta das salas com situação (livre/ocupada) consultada na API
- Login pela topbar com e-mail e senha (`POST /auth/login`), permanecendo na página após entrar; quem direciona é o acesso **Agendamento de Salas** do portal, conforme o perfil: `USER` vai para o agendamento comum e `ADMIN` para o administrativo
- Tela administrativa `/agendamento-admin`: várias salas por reserva, duração até o fim do dia via stepper com atalhos, escolha do solicitante e reserva da Arena (sala restrita de eventos, exclusiva de `ADMIN`) — a reserva aparece nos **Minhas reservas** da pessoa escolhida
- Confirmação de reserva pelo backend real via `POST /api/agendamento`
- Tela **Minhas reservas** com reservas futuras e passadas do usuário
- Assistente com Ollama local para interpretar solicitações

O login corporativo e as chamadas ao Graph estão planejados. A [arquitetura](docs/arquitetura.md) descreve a transição, as dependências da TI e o destino dos dados. Para testar hoje, use os comandos abaixo. O [roteiro de validação](docs/fluxo-mockado.md) distingue o mock da tela, o futuro simulador HTTP do Graph e a homologação com uma caixa de teste.

## Estrutura

```text
agendamento-salas/
├── backend/    # API REST - Java 21, Spring Boot 4.1, Maven
├── frontend/   # Portal - Angular 21, TypeScript, componentes standalone
├── mock/       # API falsa em Node para rodar o frontend sem backend
├── docs/       # Arquitetura, regras de negócio, fluxo e padrão Git
└── AGENTS.md   # Instruções do projeto
```

## Pré-requisitos

- JDK 21+
- Node.js 22+ e npm
- MySQL (apenas para o backend; o mock da API não precisa)

## Como rodar (Windows)

### Backend (http://localhost:8080)

```powershell
cd backend
copy .env.example .env   # preencha DB_USERNAME, DB_PASSWORD e JWT_SECRET
.\mvnw.cmd spring-boot:run
```

As migrations do Flyway criam o schema e os usuários de demonstração (`admin@teste.com` e `usuario@teste.com`), todos com a senha de demonstração definida no seed.

#### Build no IntelliJ (MapStruct)

Importe `backend\pom.xml` como projeto Maven e use JDK 21 no SDK do projeto e no Maven Runner. Em **Settings > Build, Execution, Deployment > Build Tools > Maven > Runner**, habilite **Delegate IDE build/run actions to Maven**.

As implementações `*MapperImpl.java` são geradas pelo MapStruct em `backend\target\generated-sources\annotations`; não devem ser copiadas para os fontes nem versionadas. A pasta `target` na raiz também é ignorada para evitar artefatos de uma configuração antiga da IDE.

Se ocorrer `FilerException: Attempt to recreate a file ...MapperImpl`, remova qualquer marcação de **Sources/Generated Sources Root** do `target` da raiz em **Project Structure > Modules**, execute **Reload All Maven Projects** e compile novamente:

```powershell
cd backend
.\mvnw.cmd clean test
```

### Frontend (http://localhost:4200)

```powershell
cd frontend
npm.cmd start
```

O frontend consome somente a API do backend em `http://localhost:8080`. O servidor de desenvolvimento usa a porta 4200 e o `proxy.conf.json`, que encaminha ao backend (8080) apenas `/oauth2/authorization/**` e `/api/auth/sso/**`, rotas do login Microsoft (veja abaixo).


### Mock da API (sem backend e sem MySQL)

```powershell
node mock\mock-api.js
```

O mock responde em `http://localhost:8080` com a lista de salas para a tela de busca. Ele não implementa `/auth/login` nem `/api/agendamento`: para testar login e confirmação de reserva, use o backend.

## Como testar

```powershell
# Backend (sempre com clean: compilados antigos de outra máquina conflitam)
cd backend
.\mvnw.cmd clean test

# Frontend (a partir de backend)
cd ..\frontend
npm.cmd ci
npm.cmd test -- --watch=false
npm.cmd run build
```

## Login com a Microsoft (Entra ID)

A tela `/login` tem o botão **Entrar com a Microsoft**. O fluxo é code + PKCE, conduzido pelo Spring Security no backend, e só funciona pela porta 4200 (o cookie de sessão curta precisa estar no mesmo host do retorno).

| Item | Valor |
| --- | --- |
| Redirect URI (tipo **Web**, a ser cadastrada pela TI) | `http://localhost:4200/api/auth/sso/retorno/microsoft` |
| Início do fluxo | `GET http://localhost:4200/oauth2/authorization/entra` |
| Troca pelo token da aplicação | `POST /api/auth/sso/sessao` |

Configuração em `backend/.env` (modelo em `.env.example`):

```properties
ENTRA_ENABLED=true
ENTRA_TENANT_ID=<tenant>
ENTRA_CLIENT_ID=<client id do app Salas>
ENTRA_CLIENT_SECRET=<secret>
ENTRA_REDIRECT_URI=http://localhost:4200/api/auth/sso/retorno/microsoft
```

Sem `ENTRA_ENABLED=true`, o botão devolve a `/login` com o aviso de que o acesso Microsoft está indisponível. O backend só emite o token se `tid` e `oid` da conta estiverem vinculados a um usuário ativo (colunas `microsoft_tenant_id` e `microsoft_object_id` da tabela `usuarios`, migration V9); contas sem vínculo recebem `403`, mesmo que o e-mail coincida. Ainda não existe tela ou rotina para vincular: hoje o vínculo é feito diretamente no banco.

Em produção, o frontend e o backend precisam responder no mesmo host, com `/oauth2/authorization/**` e `/api/auth/sso/**` encaminhados ao backend e a Redirect URI de produção cadastrada no app.

## Login por e-mail e senha

1. Na tela `/login`, clique em **Entrar com e-mail e senha**.

2. Informe o e-mail e a senha da conta e confirme.
3. O frontend chama `POST /auth/login`; o backend emite um JWT e o nome e o perfil vêm de `GET /api/usuarios/me`.

Os usuários criados pelas migrations compartilham a senha de demonstração definida no seed. O portal não tem acesso separado para administradores: com sessão ativa, o acesso **Agendamento de Salas** leva `ADMIN` para `/agendamento-admin` e `USER` para `/agendamento`; sem sessão, o clique abre o login e segue para a tela do perfil após autenticar.

As telas de agendamento só abrem com sessão ativa: sem login, o guard devolve o usuário ao portal. O botão **Sair** encerra a sessão e redireciona para o portal.

## Fluxo do MVP

1. Usuário acessa o Portal e entra com e-mail e senha; o login pela topbar permanece no portal — quem direciona é o acesso **Agendamento de Salas**
2. Seleciona **Agendamento de Salas** — com sessão, direciona para a tela do perfil (`USER` comum, `ADMIN` administrativa); sem sessão, o clique abre o login e segue para a mesma tela após autenticar
3. A tela já exibe a planta: informe data, horário, duração e quantidade de pessoas no painel
4. O sistema mostra as salas livres na planta
5. Usuário escolhe uma sala livre e revisa o resumo; no modo administrativo escolhe várias salas, ajusta a duração com o stepper até o fim do dia e pode reservar a Arena (sala restrita de eventos, exclusiva de `ADMIN`)
6. A reserva é registrada pela API e a tela mostra a confirmação
7. Em **Minhas reservas** (topbar) o usuário vê suas reservas; as reservas que um administrador fez para outra pessoa aparecem nos Minhas reservas dessa pessoa
8. **Sair** encerra a sessão e volta ao portal

## Documentação

| Documento | Conteúdo |
|---|---|
| [AGENTS.md](AGENTS.md) | Instruções, regras gerais e identidade visual do projeto |
| [docs/arquitetura.md](docs/arquitetura.md) | Estado atual e evolução prevista |
| [docs/contratos-api.md](docs/contratos-api.md) | Contratos JSON das APIs |
| [docs/fluxo-mockado.md](docs/fluxo-mockado.md) | Fluxo de demonstração |
| [docs/regras-negocio.md](docs/regras-negocio.md) | Regras e validações da busca |
| [docs/padrao-git.md](docs/padrao-git.md) | Branches, Conventional Commits, PRs e versionamento |

## Versionamento

Git Flow (`main` / `develop` / `feature/*`), Conventional Commits e Semantic Versioning - detalhes em [docs/padrao-git.md](docs/padrao-git.md).
