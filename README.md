# Agendamento de Salas

[![CI](https://github.com/LucasAbreu-94/agendamento-salas/actions/workflows/ci.yml/badge.svg)](https://github.com/LucasAbreu-94/agendamento-salas/actions/workflows/ci.yml)

Portal corporativo para consultar e reservar salas. Hoje o backend grava as reservas no MySQL. A etapa aprovada de integração usa o Entra ID para login e o Exchange Online como fonte de disponibilidade e reuniões.

## Estado atual

- Planta das salas com situação (livre/ocupada) consultada na API
- No modo `local`, login pela topbar com e-mail e senha (`POST /auth/login`), permanecendo na página após entrar; quem direciona é o acesso **Agendamento de Salas** do portal, conforme o perfil: `USER` vai para o agendamento comum e `ADMIN` para o administrativo

- Tela administrativa `/agendamento-admin`: várias salas por reserva, duração até o fim do dia via stepper com atalhos, escolha do solicitante e reserva da Arena (sala restrita de eventos, exclusiva de `ADMIN`) — a reserva aparece nos **Minhas reservas** da pessoa escolhida
- Confirmação de reserva pelo backend real via `POST /api/agendamento`
- Tela **Minhas reservas** com reservas futuras e passadas do usuário
- Assistente com Ollama local para interpretar solicitações

O login corporativo tem contrato definido na **issue #202**, com implementação local e homologação corporativa pendente:
 `APP_AUTH_MODE=local` (padrão dev) ou `entra` (padrão do profile `prod`). O [guia de autenticação Entra](docs/autenticacao-entra.md) reúne configuração, segurança, checklist da TI, testes e limites; não representa homologação concluída. As chamadas ao Graph continuam em etapas posteriores e **não fazem parte da #202**. A [arquitetura](docs/arquitetura.md) descreve a transição e o destino dos dados. Para testar localmente, use os comandos abaixo. O [roteiro de validação de calendário](docs/fluxo-mockado.md) distingue o mock da tela, o futuro simulador HTTP do Graph e a homologação com uma caixa de teste.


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

No modo `local`, as migrations do Flyway criam o schema e os usuários de demonstração (`admin@teste.com` e `usuario@teste.com`), todos com a senha de demonstração definida no seed. Essas credenciais não habilitam login em modo `entra`.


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

O frontend consome somente a API do backend em `http://localhost:8080`.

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

## Login

### Modo local (desenvolvimento)

O roteiro abaixo descreve o modo `APP_AUTH_MODE=local`, padrão de desenvolvimento. O contrato da #202 preserva esse modo; no profile `prod`, o padrão passa a ser `entra`.

1. Na topbar, clique em **Entrar**.

2. Informe o e-mail e a senha da conta e confirme.
3. O frontend chama `POST /auth/login`; o backend emite um JWT e o nome e o perfil vêm de `GET /api/usuarios/me`.

Os usuários criados pelas migrations compartilham a senha de demonstração definida no seed. O portal não tem acesso separado para administradores: com sessão ativa, o acesso **Agendamento de Salas** leva `ADMIN` para `/agendamento-admin` e `USER` para `/agendamento`; sem sessão, o clique abre o login e segue para a tela do perfil após autenticar.

As telas de agendamento só abrem com sessão ativa: sem login, o guard devolve o usuário ao portal. O botão **Sair** encerra a sessão e redireciona para o portal.

### Modo Entra (issue #202, homologação pendente)


- Configurar `APP_AUTH_MODE=entra`, `APP_FRONTEND_URL=http://localhost:4200`, `ENTRA_TENANT_ID` e `ENTRA_CLIENT_ID` (UUIDs), `ENTRA_CLIENT_SECRET` por cofre/ambiente seguro e `ENTRA_REDIRECT_URI=http://localhost:8080/login/oauth2/code/entra`. Adaptar as URLs para HTTPS nos ambientes publicados.
- Consultar `GET /auth/config` (`{ "mode": "entra" }`) e iniciar pelo backend em `/oauth2/authorization/entra`. O retorno é `/portal?login=success` ou `/portal?login=error`; confirmar a sessão em `GET /api/usuarios/me` com cookies, mantendo o modelo atual de perfil.
- Login OIDC single tenant: membros com `tid`/`oid` UUID e `acct=0`; convidados ou ausência de `acct` são recusados. Só `roles` contendo `ADMIN` concede administração. O vínculo JIT não usa e-mail como identidade nem cria senha utilizável.
- Sessão HttpOnly/SameSite=Lax, Secure em produção, idle de 30 minutos e duração absoluta limitada ao primeiro entre 30 minutos e o `exp` do ID token; sem refresh. Mutação e `POST /auth/logout` exigem CSRF obtido em `GET /auth/csrf`. Logout invalida somente a sessão local, não o SSO Microsoft.
- `POST /auth/login` e bearer legado não autenticam em `entra`. Somente scopes `openid profile email`, sem Graph ou `offline_access`.

Antes de habilitar o ambiente, seguir o [checklist da TI e roteiro de homologação](docs/autenticacao-entra.md). A operação inicial usa uma instância com sessões em memória; reinício invalida as sessões locais. Mudanças de `ADMIN` valem em novo login ou até o fim da janela de 30 minutos, mais propagação Entra; múltiplas instâncias exigem store protegido a definir com a TI.

## Fluxo do MVP (modo local)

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
| [docs/autenticacao-entra.md](docs/autenticacao-entra.md) | Contrato #202, configuração Entra, checklist TI, testes e limites de sessão |
| [docs/fluxo-mockado.md](docs/fluxo-mockado.md) | Fluxo de demonstração |
| [docs/regras-negocio.md](docs/regras-negocio.md) | Regras e validações da busca |
| [docs/padrao-git.md](docs/padrao-git.md) | Branches, Conventional Commits, PRs e versionamento |


## Versionamento

Git Flow (`main` / `develop` / `feature/*`), Conventional Commits e Semantic Versioning - detalhes em [docs/padrao-git.md](docs/padrao-git.md).
