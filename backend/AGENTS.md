# Backend — Instruções específicas

## Stack

- Java 21, Spring Boot 4.1 e Maven
- Spring Web MVC e Bean Validation
- JUnit 5 e Mockito
- Lombok somente quando trouxer benefício claro

## Organização

O código Java deve permanecer sob `src/main/java`. Organize preferencialmente por responsabilidade: `controller`, `service`, `dto`, `domain`, `repository`, `integration`, `config` e `exception`.

Na versão local, procure os serviços de salas e agendamentos, as portas em `port/out` e os adaptadores em `infrastructure/persistence`. Na integração Microsoft, mantenha HTTP, tokens, paginação e tradução de falhas no adaptador do Graph. Os serviços aplicam as regras de reserva e a autorização do solicitante. Consulte o [contrato do calendário](../docs/contratos-api.md) e a [arquitetura por ambiente](../docs/arquitetura.md).

## Padrões

- Controllers tratam somente HTTP; regras de negócio ficam em services.
- Use DTOs ou `record`s nas APIs; não exponha entidades diretamente.
- Valide entradas com Bean Validation e use constructor injection.
- Não use `@Autowired` em atributos, não capture `Exception` genericamente e não crie métodos grandes.
- Retorne códigos HTTP coerentes e centralize erros com `@RestControllerAdvice` quando houver tratamento de erro.

## Validação

Na pasta `backend`, execute `.\mvnw.cmd test` no Windows ou `./mvnw test` no Linux. O perfil de teste usa H2. Cubra data e intervalo inválidos, capacidade, sala inexistente, autorização e confirmação. Para as mudanças do calendário, inclua disputa com uma reserva do Outlook, resposta pendente, recusa e timeout seguido de repetição da mesma solicitação. A [issue #203](https://github.com/FourScheduler/agendamento-salas/issues/203) entrega o teste HTTP simulado para dev e CI.
