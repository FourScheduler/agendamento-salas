# Fluxo mockado do MVP

1. O usuário abre a home mockada do Portal (`/portal`) e clica em **Agendamento de Salas**, o último
   acesso da grade, depois de **Portal de Gestão Pessoal**.
2. A tela do agendamento já é o mapa: ele informa data, horário, duração e quantidade de pessoas no
   painel de resumo.
3. A API retorna as salas compatíveis com a necessidade.
4. O usuário escolhe uma sala livre na planta e revisa o resumo. O seletor de pessoas respeita a
   capacidade da sala escolhida e a linha de equipamentos permite solicitar recursos para reunião
   híbrida; a orientação para solicitar previamente à equipe de Facilities aparece somente quando
   essa opção está marcada.
5. Ao confirmar uma sala selecionada, o sucesso aparece em um pop-up (toast), sem mensagem de
   sucesso dentro do resumo da reserva. Sem token ou com token inválido, um pop-up vermelho
   solicita novo login e nenhuma reserva é confirmada.

Reservas reais são eventos no Exchange criados pelo backend com a sessão Microsoft. O servidor Node descrito no [README](../README.md) demonstra apenas a busca simulada no frontend; login e confirmação reais exigem o backend.


## Validação da integração planejada

| Ambiente | Como validar | Resultado observável |
|---|---|---|
| Dev e CI, após a [issue #203](https://github.com/FourScheduler/agendamento-salas/issues/203) | Rodar o backend contra o simulador HTTP com identidades fictícias. Exercitar consulta, criação, resposta da caixa e cancelamento. Incluir 429, timeout após criação e repetição com o mesmo identificador de transação. | A tela acompanha pendência, aceite ou recusa. Uma repetição da mesma tentativa produz um único evento. O comando do smoke será publicado com o simulador. |
| Homologação no tenant corporativo | Entrar com funcionário e administrador de teste. Reservar a mesma caixa pelo Outlook entre a consulta e a confirmação do app. Repetir com sala livre, confirmar o organizador e cancelar. | A ocupação converge com o Outlook. Apenas o aceite confirma a sala. Os convidados recebem o cancelamento do Exchange. O teste de administrador verifica o acesso à caixa do organizador. |
