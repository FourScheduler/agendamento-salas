# Regras de negócio

## Busca de salas

A busca recebe data, horário inicial, horário final (ou duração) e quantidade de pessoas.

## Capacidades

| Grupo    | Salas             | Capacidade               |
| -------- | ----------------- | ------------------------ |
| Foco     | Sala Focus        | 1 a 2 pessoas            |
| Cabine   | Cabines 01, 02, 04, 06 e 07 | individual (1 pessoa) |
| Cabine   | Cabines 03 e 05   | até 4 pessoas            |
| Diretoria| Reunião Diretoria | até 4 pessoas            |
| Tamboré  | Salas 01, 02 e 03 | até 5 pessoas            |
| Comp     | Salas 01 a 04     | 5 pessoas ou mais        |


- Reuniões com mais de 10 pessoas podem integrar salas, conforme disponibilidade.
- Entre Reunião Diretoria e Presidência, apenas Reunião Diretoria é reservável (até 4 pessoas),
  exclusivamente pelo perfil `ADMIN`. Usuário comum recebe `403` ao tentar reservá-la.
  Presidência é uma área fixa da planta, sem agendamento para USER ou ADMIN.
- Com cinco participantes, Salas 01, 02 e 03 e as Comp podem ser encontradas e selecionadas,
  conforme disponibilidade. A partir de seis, Salas 01, 02 e 03 não atendem à capacidade.
- Ao selecionar Sala 01, 02 ou 03 para cinco pessoas, o resumo exibe em destaque vermelho:
  `Para cinco pessoas nesta sala, solicite uma cadeira à equipe de Facilities.`
  A orientação vale para USER e ADMIN, sem bloquear a reserva.
- A célula da sala na planta mostra a faixa de capacidade (`1-N` ou `1`); as regras de grupo ficam na
  nota da legenda.
- A Arena não é reservável por ninguém (nem `USER` nem `ADMIN`). É uma área fixa da planta, como RH,
  Financeiro e Suporte: não tem caixa de e-mail, não consta do catálogo de salas e não aparece na busca,
  na lista nem nas sugestões do assistente.



## Equipamentos

- Reuniões híbridas que precisam de câmera ou de recursos adicionais solicitam o equipamento
  previamente à equipe de Facilities.
- O painel de resumo tem a linha `Equipamentos` com o checkbox
  `Câmera e recursos para reunião híbrida`. A nota `Solicite o equipamento previamente à equipe de
  Facilities.` aparece somente quando o checkbox estiver marcado.

## Validações

- A data não pode estar no passado.
- Agendamentos só podem ocorrer de segunda a sexta; sábados e domingos são bloqueados na seleção,
  nas consultas e na confirmação, inclusive quando a data vem de estado restaurado ou do assistente.
- Ao abrir o agendamento comum ou administrativo no sábado ou domingo, o painel inicia no próximo
  dia útil (segunda-feira), às 08h00, com duração de 1 hora. Esse horário é uma sugestão editável,
  não um novo limite mínimo. Nos dias úteis, permanece a sugestão da próxima hora cheia do dia atual.
- Não há limite máximo de antecedência para a data do agendamento.
- O horário final deve ser posterior ao horário inicial e precisa ficar dentro do mesmo dia.
- USER e ADMIN podem selecionar durações de 15 min, 30 min, 45 min, 1 h, 1h15, 1h30, 1h45 e 2 h.
  USER continua limitado a duas horas; ADMIN mantém as durações maiores dentro do mesmo dia.
- A capacidade da sala deve ser igual ou superior à quantidade de pessoas.
- Com sala selecionada, o seletor de pessoas trava na capacidade da sala e mostra
  `Esta sala comporta até N pessoas.`; se a seleção exceder a capacidade, a quantidade é reduzida
  para o máximo da sala.
- Apenas salas disponíveis podem ser exibidas e selecionadas.
- Clicar novamente em uma sala selecionada na planta desfaz sua seleção, sem alterar os filtros.
- O usuário deve confirmar os dados antes de concluir a reserva.

## Perfil administrativo

A tela `/agendamento-admin` é restrita a usuários com perfil `ADMIN` (guard de rota no frontend e regras no backend). O portal não mostra um acesso separado: com sessão ativa, o acesso **Agendamento de Salas** direciona para a tela correspondente ao perfil (`USER` → `/agendamento`, `ADMIN` → `/agendamento-admin`); sem sessão, o clique abre o login e, depois de autenticar, segue para a mesma tela conforme o perfil.

A tela administrativa usa o mesmo layout da tela comum (planta de salas + painel de resumo), sem assistente ou aviso visual de acesso restrito; o mapa fica mais próximo do cabeçalho. Em relação à tela comum:

- Pode selecionar mais de uma sala por reserva, clicando em cada sala na planta; cada sala também pode ser removida individualmente pelo botão no resumo, desfazendo sua seleção na planta. A capacidade considerada é a soma das salas escolhidas (sala sem capacidade definida não limita as pessoas)
.
- Pode agendar até o dia inteiro: a duração usa um stepper de 15 em 15 minutos, com mínimo de 15 min, do horário inicial até o fim do dia, com atalhos `15 min`, `30 min`, `45 min`, `1 h`, `1h30`, `2 h`, `4 h` e `Dia inteiro` (o limite de 120 minutos vale apenas para `USER`). Os atalhos respeitam o tempo restante no dia. Ao trocar o horário inicial, uma duração que passaria da meia-noite é reduzida para a última opção válida.
- A reserva é sempre organizada pelo próprio usuário Microsoft autenticado; não há busca de usuários cadastrados para reservar em nome de terceiros.

- Pode reservar a Reunião Diretoria (restrita ao `ADMIN`); o backend valida o perfil e recusa usuário comum com `403`.

- A reserva aparece em **Minhas reservas** do organizador; o backend registra criação e cancelamento em logs com a identidade Microsoft e o ID do evento.


## Sessão e acesso

- A sessão da aplicação tem prazo fixo, sem renovação: `USER` 1 hora (`JWT_EXPIRATION_SECONDS=3600`) e `ADMIN` 8 horas (`JWT_ADMIN_EXPIRATION_SECONDS=28800`). Ao receber `401` da API após expirar, o frontend encerra a sessão e abre o SSO.

- O token que permite ao backend consultar o calendário Microsoft é separado da sessão da aplicação; a validade do refresh token não estende a sessão do usuário.
- O assistente na tela comum usa a identidade Microsoft. A conversa pertence ao usuário que a iniciou e vence após 30 minutos sem uso; desaparece ao reiniciar o backend e, após confirmar uma reserva, é removida. A busca usa o calendário e não sugere sala restrita a `USER`.

- As telas de agendamento (`/agendamento` e `/agendamento-admin`) só abrem com sessão ativa; sem login, o guard de rota devolve o usuário ao portal.

- O acesso do portal encaminha à tela do perfil. Sem sessão, solicita SSO Microsoft antes de abrir o agendamento; o acesso pela topbar preserva o destino atual.

- O botão **Sair** encerra a sessão e redireciona para o portal.
- Em **Minhas reservas**, o botão de voltar segue o perfil: `ADMIN` volta para `/agendamento-admin` e `USER` para `/agendamento`.

## Reservas no Exchange

A API mantém as reservas no calendário Exchange do próprio funcionário. As regras de capacidade, duração, sala restrita e seleção de salas são aplicadas antes de criar o evento. Reservar em nome de terceiros não é suportado.


A disponibilidade pode mudar entre a seleção e o convite. Se outra pessoa reservar pelo Outlook, a planta deve refletir a ocupação na atualização seguinte. A aplicação só mostra uma sala como confirmada depois do aceite da caixa. Se a caixa recusar, informar qual sala recusou. Em seleção múltipla, acompanhar cada resposta até a decisão de produto para o aceite parcial.

O cancelamento da reunião inteira pelo organizador aciona os avisos aos convidados no Exchange. A planta exibe a sala livre após consultar sua disponibilidade. O cancelamento por administrador também abrange reuniões criadas no Outlook e depende de autorização para atuar no calendário do organizador. Ao tratar recorrência, explicitar se a ação afeta apenas uma ocorrência ou toda a série.
