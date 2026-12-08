# ADR-004: Transactional Outbox

- **Status:** Pendente
- **Data:** 2026-12-08
- **Issue:** #79

## Contexto

Na SAGA de compra (ADR-002), o Serviço de Reservas grava o estado da compra no seu banco e precisa avisar o Serviço de Eventos e Assentos por mensagem (`assento.reservar`, `assento.vender`, `assento.liberar`). São dois sistemas diferentes, o PostgreSQL e o RabbitMQ, e não existe uma transação que abranja os dois. Se o serviço gravar a compra e cair antes de publicar a mensagem, o assento nunca é reservado nem liberado. Se publicar antes de gravar e a transação falhar, o assento muda por causa de uma compra que não existe.

A proposta do projeto escolheu o padrão **Transactional Outbox** para resolver esse problema, e o ADR-001 exige *publisher confirms* para que a mensagem só conte como enviada depois que o broker a recebeu. Ficaram em aberto as decisões abaixo, listadas no índice dos ADRs:

1. Como as mensagens saem da tabela: consulta periódica ou captura de mudanças (CDC).
2. Com que frequência.
3. Quando uma mensagem é marcada como enviada.
4. Em que ordem as mensagens são publicadas.
5. O que acontece com as mensagens já enviadas.
6. O que acontece com mais de uma instância do publicador.

Os critérios que orientam a decisão são os da proposta: **nenhum evento perdido** ao derrubar um serviço ou o broker durante a publicação, **compensação em 100% das compras** cujo pagamento falhar e simplicidade, para uma equipe de seis pessoas em um semestre.

## Decisão

Cada serviço que publica mensagens grava a mensagem numa tabela `outbox_event` do próprio banco, **na mesma transação** que altera o estado do negócio. Um publicador separado, o **relay**, lê essa tabela e publica no RabbitMQ.

1. **Consulta periódica à tabela (polling).** Uma rotina agendada (`@Scheduled`) lê as mensagens pendentes. Não é usado CDC.
2. **Frequência configurável.** O intervalo entre ciclos é `outbox.relay.intervalo-ms`: 5 segundos por padrão e 1 segundo nos testes de carga, em que a compensação precisa terminar em 10 segundos. Cada ciclo publica no máximo um lote de mensagens (`outbox.relay.lote`, 100 por padrão).
3. **Enviada só depois da confirmação do broker e do roteamento.** O relay publica cada mensagem como persistente, com *publisher confirms* e a opção `mandatory`, e espera a confirmação por até `outbox.relay.timeout-confirmacao-ms` (5 segundos). A mensagem só é marcada como processada se o broker confirmar o recebimento (*ack*) **e** ela tiver sido roteada para pelo menos uma fila. Recusa (*nack*), mensagem devolvida por falta de fila, broker inacessível ou confirmação que não chega deixam a mensagem pendente para o próximo ciclo.
4. **Ordem de criação, parando na primeira falha.** As mensagens são lidas da mais antiga para a mais nova. Se uma não for confirmada, o ciclo para ali, e ela e as seguintes são reenviadas no próximo ciclo, na mesma ordem. Assim, um `assento.liberar` nunca é publicado antes do `assento.reservar` da mesma compra.
5. **As mensagens enviadas permanecem na tabela**, marcadas como processadas. Elas servem de registro do que foi publicado e ajudam na depuração e nos testes de resiliência. Não há rotina de limpeza.
6. **Uma instância do publicador por serviço.** O projeto roda uma instância de cada serviço, então não há disputa entre publicadores.

A entrega resultante é **"pelo menos uma vez"**: se o serviço cair entre a confirmação do broker e a gravação da marca de processada, a mensagem é publicada de novo no ciclo seguinte. Isso é aceitável porque os comandos são idempotentes (ADR-003) e cada mensagem leva no `messageId` o id do registro no Outbox, igual em todos os reenvios.

O formato das mensagens e a topologia no RabbitMQ estão em `docs/mensageria.md`.

## Alternativas consideradas

**Publicar direto no RabbitMQ, sem Outbox.** Descartada. É justamente o problema descrito no contexto: sem transação comum entre o banco e o broker, uma falha entre as duas operações deixa a compra e o assento em estados diferentes, o que viola o critério de compensação em 100% dos casos.

**Captura de mudanças (CDC), com Debezium lendo o log do PostgreSQL.** Descartada. Publica com menos atraso e sem consultas periódicas, mas exige mais dois componentes no ambiente (o Debezium e um conector, normalmente rodando sobre o Kafka Connect) e configuração do log de replicação do PostgreSQL. Para a carga prevista, a consulta periódica atende com folga, e o atraso de até um intervalo é absorvido pelo prazo de pagamento.

**Marcar como enviada logo após publicar, sem esperar a confirmação.** Descartada. Se o broker cair com a mensagem ainda em memória, ela se perde e já consta como enviada. Contraria o ADR-001.

**Publicar o lote inteiro e só depois conferir as confirmações.** Descartada. Seria mais rápido, mas uma falha no meio do lote permitiria que mensagens posteriores chegassem antes de uma anterior que será reenviada, quebrando a ordem entre comandos da mesma compra. A carga do projeto não justifica a complexidade de reordenar.

**Apagar as mensagens após a confirmação, ou limpá-las periodicamente.** Adiada. Num sistema em produção, a tabela cresceria sem limite, e seria necessária uma rotina que apagasse as mensagens processadas há mais de alguns dias. No escopo do projeto, o volume é pequeno, e manter o histórico ajuda a demonstrar e verificar a entrega.

**Várias instâncias do publicador, com bloqueio de linhas (`SELECT ... FOR UPDATE SKIP LOCKED`).** Adiada. Permitiria escalar o relay horizontalmente, mas a ordem entre comandos da mesma compra deixaria de ser garantida sem um particionamento por compra. Com uma instância por serviço, o problema não existe.

## Consequências

- Nenhuma mensagem se perde se o serviço ou o broker cair: a mensagem fica pendente no banco até ser confirmada.
- Os consumidores precisam ser idempotentes, porque a mesma mensagem pode chegar mais de uma vez.
- Há um atraso de até um intervalo do relay entre a gravação e a publicação. Nos testes de carga, o intervalo de 1 segundo mantém a compensação dentro de 10 segundos.
- Uma mensagem que nunca é confirmada, por exemplo por falta de fila, trava as seguintes do mesmo serviço até o problema ser corrigido. É o preço da ordem garantida; o log do relay registra cada falha.
- A tabela `outbox_event` cresce sem limite. Uma rotina de limpeza fica como melhoria futura.
- O Serviço de Pagamentos também grava seus eventos num Outbox, mas o relay dele ainda não publica no RabbitMQ, porque nenhum serviço consome esses eventos hoje. Quando houver consumidor, o mesmo padrão deste ADR se aplica.
