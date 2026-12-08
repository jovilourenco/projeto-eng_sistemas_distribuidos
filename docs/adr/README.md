# Registros de Decisões Arquiteturais (ADRs)

Cada ADR registra uma decisão técnica relevante do TicketFlow: o contexto que exigiu a decisão, o que foi decidido, as alternativas avaliadas e as consequências da escolha.

Um ADR fica "Pendente" enquanto está em revisão no PR e passa a "Aceito" após a aprovação. Um ADR aceito não é editado. Se a decisão mudar, um novo ADR é criado com status "Aceito", e o antigo passa a "Substituído por ADR-00X".

| ADR | Título | Status |
| :--- | :--- | :--- |
| [ADR-001](ADR-001-broker-de-mensagens.md) | Broker de mensagens | Aceito |
| [ADR-002](ADR-002-saga-orquestrada-pelo-servico-de-reservas.md) | Coordenação da SAGA de compra | Aceito |
| [ADR-003](ADR-003-fonte-da-verdade-do-status-do-assento.md) | Fonte da verdade do status do assento | Aceito |
| [ADR-004](ADR-004-transactional-outbox.md) | Transactional Outbox | Pendente |
| [ADR-006](ADR-006-adaptacao-ao-kit-de-avaliacao.md) | Adaptação ao kit de avaliação do professor | Aceito |

O ADR-006 foi numerado como ADR-004 durante a revisão. A migração já aplicada `V202611211200__reserva_varios_assentos.sql` ainda cita "ADR-004" para a compra de 1 a 4 assentos (tudo ou nada); essa referência é ao ADR-006. Migrações aplicadas não são editadas.

## Próximos ADRs

Decisões já identificadas como necessárias, a registrar antes da implementação das partes correspondentes:

| ADR | Tema | Decisões em aberto |
| :--- | :--- | :--- |
| ADR-005 | API Gateway e segurança | Onde o token JWT emitido pelo Keycloak é validado (só no gateway ou também em cada serviço); papéis de usuário comum e gestor de eventos; algoritmo e chave do *rate limiting* (por usuário ou por IP); uso da mesma instância de Redis para *rate limiting* e para as travas de assento |

## Modelo

```markdown
# ADR-00X: Título

- **Status:** Pendente | Aceito | Substituído por ADR-00Y
- **Data:** aaaa-mm-dd
- **Issue:** #N

## Contexto
## Decisão
## Alternativas consideradas
## Consequências
```
