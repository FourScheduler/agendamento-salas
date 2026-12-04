# Frontend — Instruções específicas

## Stack e organização

- Angular 21, TypeScript, CSS, Angular Router e HttpClient.
- Use componentes standalone e Signals quando forem úteis.
- Organize `src/app` em `core/`, `shared/` e `features/` (como `portal`, `agendamento`, `salas` e `reservas`).

## Padrões

- Componentes pequenos, tipados e sem lógica de negócio relevante no template.
- Use serviços para chamadas HTTP; não use `any` sem justificativa.
- Modele interfaces reutilizáveis, trate carregamento, sucesso, vazio e erro.
- Garanta responsividade básica e acessibilidade em botões e campos.
- O Angular chama apenas endpoints do Spring Boot. Nunca chama diretamente Gemini, OpenAI, Azure OpenAI ou Microsoft Graph.

## Visual e fluxo

Para ajustes no Portal, planta, resumo, assistente ou Minhas reservas, siga os [padrões visuais](../docs/padroes-visuais.md) e as [regras por perfil](../docs/regras-negocio.md). Na transição para o Graph, obtenha perfil e estados pela API do Spring Boot. Mostre a situação da consulta e da resposta de cada sala conforme o [contrato de calendário](../docs/contratos-api.md).

## Validação

Na pasta `frontend`, instale as dependências com `npm ci`. Rode `npm test -- --watch=false` e `npm run build`. Ao alterar a planta, teste a troca rápida de filtros. Ao alterar a confirmação, teste pendência, recusa e aceite. Ao alterar acesso, teste a navegação de funcionário e administrador.
