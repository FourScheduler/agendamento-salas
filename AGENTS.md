# Agendamento de Salas

Este repositório contém o portal Angular e a API Spring Boot de **Salas**. A versão atual autentica usuários e grava reservas localmente. As issues de integração Microsoft introduzem SSO corporativo e calendário Exchange por etapas. Trabalhe sobre o comportamento e o ambiente definidos na issue.

| Ao alterar | Consulte |
|---|---|
| Identidade, persistência, calendário ou ambiente | [Arquitetura, transição e decisões em aberto](docs/arquitetura.md) |
| Endpoint, erro ou estado de confirmação | [Contratos da API e do provedor de calendário](docs/contratos-api.md) |
| Capacidade, seleção múltipla, perfil ou cancelamento | [Regras de negócio](docs/regras-negocio.md) |
| Backend ou frontend | [Guia do backend](backend/AGENTS.md) ou [guia do frontend](frontend/AGENTS.md) |
| Portal, planta ou resumo | [Padrões visuais](docs/padroes-visuais.md) e [fluxo de demonstração](docs/fluxo-mockado.md) |
| Execução, testes ou entrega | [README](README.md) e [fluxo Git](docs/padrao-git.md) |

O Angular consome a API do backend. Use dados fictícios no desenvolvimento e consulte `backend/.env.example` para a configuração local. Guarde credenciais e tokens no ambiente autorizado. Para cada mudança de comportamento, valide a camada afetada com os comandos do respectivo guia e registre o resultado na entrega.
