# Integração da issue #50

Estado desta branch: a máquina de estados da SAGA, o processamento das respostas de assento, o reenvio de comandos, a resolução das tentativas incertas e o contrato atômico de `POST /pagamentos/resolver` estão implementados. As PRs #74 e #78 foram mescladas apenas nesta branch; as PRs originais seguem abertas. Os fluxos principais foram exercitados por HTTP em 08/12/2026 com PostgreSQL, Redis e RabbitMQ locais, conforme abaixo. O bloqueio de roteamento de `compra.concluida` encontrado nesses testes foi corrigido de forma aditiva na #50 e revalidado com duas compras consecutivas.

## PR #71 / issue #53: expiração integrada

A PR #71 foi incorporada à `dev` e sincronizada nesta branch. O `ExpiracaoReservaScheduler` busca periodicamente compras vencidas e conduz a transição para `COMPENSANDO`. A consulta e o método `processarPrazos` que existiam no `SagaScheduler` desta branch foram removidos para evitar dois agendadores expirando a mesma compra. A #50 continua responsável por receber `assento.liberado`, passar a `CANCELADA` e remover a trava Redis da compra.

Compras em `INICIADA` ou `AGUARDANDO_PAGAMENTO` agora são examinadas pelo agendador da #53. O prazo vencido durante `PROCESSANDO_PAGAMENTO` continua sendo tratado após a operação `resolver`.

## PR #78 / issue #51: cliente integrado localmente

A PR #78 define `PagamentoClient.cobrar(...)`, com os resultados `APROVADO`, `RECUSADO` e `INDISPONIVEL`. O orquestrador consome `PagamentoGateway.cobrar(chaveTentativa, cobranca)` e `PagamentoGateway.resolver(chaveTentativa)`. O adaptador `PagamentoGatewayHttpAdapter` usa o cliente da #51 para cobrar e chama `POST /pagamentos/resolver` para consultar ou anular uma tentativa incerta, sem alterar o cliente original.

O adaptador preserva a chave `idCompra:numeroTentativa` e trata `INDISPONIVEL` como `DESCONHECIDO`, pois o cliente da #51 também produz esse resultado em timeout ou HTTP 409. A saga não repete `cobrar` automaticamente: `resolver` obtém `APROVADO`, `RECUSADO` ou `ANULADA` na mesma chave. O pagamento responde `409` com `status=ANULADA` para uma cobrança tardia.

O ADR-002 propõe prazo total de 700 ms para a chamada, enquanto o ADR-006 exige que o cenário simulado `ATRASAR` de 3 s seja aceito. Essa diferença precisa de uma decisão explícita antes de fechar a configuração do cliente.

## PR #74 / issue #49: relay integrado localmente

A issue #49 e a PR #74 permanecem abertas no GitHub. Nesta branch, o relay e seus testes foram mantidos como na PR #74: mensagens JSON persistentes, confirmação e roteamento, parada do lote na primeira falha e topologia durável. A resolução do merge preservou também a consulta do Outbox usada pelo reenvio de comandos da #50 e o consumidor das respostas. A propriedade `reserva.mensageria.habilitada` continua desativada por padrão nos testes isolados e está ativada para o `reserva-service` no `docker-compose.yml`.

### Roteamento de `compra.concluida`

Depois de uma compra concluída, a #50 grava `compra.concluida` no mesmo Outbox dos comandos de assento. O `OutboxPublicador` da #49 publica todos os registros no exchange `ticketflow.assento`. Sem uma binding para `compra.concluida`, o RabbitMQ devolvia `NO_ROUTE`; o relay mantinha esse evento pendente e interrompia o lote, deixando os comandos de compras posteriores sem publicação.

A classe `NotificacaoMensageriaConfig` da #50 agora declara a fila durável `notificacao.compra.concluida` e a vincula a `ticketflow.assento` pela chave `compra.concluida`. O relay e a topologia de comandos da PR #74 permanecem intactos. Esta é a rota mínima necessária para preservar os eventos e liberar as sagas seguintes. O Serviço de Notificações ainda precisa consumir a fila com idempotência; essa implementação não faz parte desta correção.

Para continuar **somente o teste**, foi criada no RabbitMQ local a fila durável `issue50.compra.concluida.test`, vinculada a `ticketflow.assento` pela chave `compra.concluida`. Ela permite que o relay avance, mas não representa a topologia final de notificações. Os resultados abaixo dependem desse ajuste temporário no broker. A fila foi removida ao final dos testes.

## Teste de ponta a ponta em 08/12/2026

As requisições foram feitas às APIs locais em `localhost:8081` (Eventos e Assentos), `:8082` (Pagamentos) e `:8083` (Reservas). O evento de teste foi o ID 7, com assentos 16 a 20 e valor de R$ 50,00. O serviço de Reservas usou o banco isolado `reserva_issue50_e2e_20261208`: o banco persistente anterior `reserva_db` foi preservado porque sua migração `V202610301630` tem checksum diferente do código atual. As imagens de aplicação foram montadas com os JARs da branch e um Dockerfile temporário fora do repositório, após o build completo do Dockerfile original ficar preso no download de dependências.

| Cenário | Observação por HTTP e infraestrutura |
| --- | --- |
| Aprovação | Reserva `f3f932f5-cf2c-3fd6-9ef0-78400ba6e3db` chegou a `CONCLUIDA`/`CONFIRMADA`; assento 16 `VENDIDO`. |
| Recusa | Reserva `1cfcfc4b-68fc-3cf6-9127-586f9f9b0ceb` retornou 402 e terminou `CANCELADA`/`PAGAMENTO_RECUSADO`; assento 17 `DISPONIVEL`, sem trava Redis. |
| Assento indisponível | Reserva `8189815b-b0dd-39ed-9435-d32165fbeab6` terminou `CANCELADA`/`ASSENTO_INDISPONIVEL`; assento 16 permaneceu `VENDIDO`. A trava do assento 16 foi removida apenas no ambiente de teste para exercitar a resposta de Eventos e Assentos. |
| Pagamento incerto sem cobrança | Com Pagamentos parado, a API retornou 202/`PROCESSANDO_PAGAMENTO`; após reinício, `resolver` gravou uma tentativa `ANULADA`, sem valor, e a reserva `b9acefc3-c58a-31db-93de-f1b3e0cc6b47` voltou a `AGUARDANDO_PAGAMENTO`, com assento 18 ainda `RESERVADO`. |
| Pagamento incerto com cobrança existente | Com Pagamentos parado, a API retornou 202; ao religar o serviço, a cobrança da tentativa 1 foi registrada por HTTP antes da reconciliação. A reserva `f07ece9b-7d5a-3515-b69d-2583d9d18615` terminou `CONCLUIDA`/`CONFIRMADA`, assento 19 `VENDIDO`, ingresso `PAGO`; há uma única linha de pagamento `APROVADO`, R$ 50,00. Repetir o pagamento com a mesma chave retornou 200 e a mesma compra. |
| Prazo vencido | O prazo da reserva `0906fcaf-9731-32cd-b654-07ed03d6d551` foi antecipado apenas no banco isolado de teste. O agendador da #53 levou a compra a `CANCELADA`/`PRAZO_VENCIDO`; assento 20 `DISPONIVEL`. |

Ao fim da primeira bateria, o Outbox do banco de teste continha 6 `assento.reservar`, 2 `assento.vender`, 2 `assento.liberar` e 2 `compra.concluida`, todos marcados como processados com a fila temporária presente.

Após a correção, duas novas compras consecutivas foram feitas sem binding manual: `172eb915-ab41-3269-84f2-ed4d96e4fafd` (assento 17) e `dd4e4d5d-9743-334e-9711-500f4b7fd697` (assento 20) terminaram `CONCLUIDA`, com os assentos `VENDIDO`. O segundo `assento.reservar` passou após o primeiro `compra.concluida`. A fila `notificacao.compra.concluida` foi declarada automaticamente, é durável e continha as duas novas mensagens. Todos os eventos do Outbox estavam marcados como processados. O teste `NotificacaoOutboxIntegrationTest` reproduziu o `NO_ROUTE` antes da mudança e passou depois dela com RabbitMQ real.

## Validação para fechar a #50

Os fluxos principais acima passaram no ambiente local, incluindo duas compras consecutivas sem fila de teste criada manualmente. A configuração do timeout da #51 diante de `ATRASAR` segue pendente de decisão entre os ADRs 002 e 006.

O pedido `assento.verificar` descrito nos ADRs 002 e 003 ainda não tem produtor nem formato definido em `docs/mensageria.md`; o tratamento no orquestrador deve ser concluído quando esse contrato existir.
