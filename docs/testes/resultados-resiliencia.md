# Resultados dos testes de resiliência

Gerado por `scripts/teste_resiliencia.py` em 09/12/2026 22:52 UTC, com o `docker compose` da raiz do repositório (configuração padrão).

## Cenário 1 — RabbitMQ fora do ar durante as compras

Objetivo: nenhum comando perdido ao derrubar o broker durante a publicação (ADR-004). 10 compras, cada uma com 1 assento, reserva e pagamento (APROVAR) enviados com o broker parado.

Evento 1 criado com 10 assentos.
`docker compose stop rabbitmq` às 22:52:14 UTC.
Requisições com o broker parado: códigos HTTP 201: 10, 202: 10; mín 10 ms · média 39 ms · máx 492 ms.

Situação 12 s depois, ainda com o broker parado:
- Outbox do Serviço de Reservas: 10 comando(s) pendente(s) (processado = false)
- Estado das reservas: INICIADA: 10
- Assentos do evento: {'DISPONIVEL': 10}
- Cobranças no Serviço de Pagamentos: 0

- **OK**: a API continua aceitando reservas e pedidos de pagamento sem o broker (nenhum 5xx)
- **OK**: os comandos ficam guardados no Outbox enquanto o broker está fora
- **OK**: nenhuma cobrança antes de os assentos serem reservados

`docker compose start rabbitmq` às 22:52:28 UTC.
Todas as compras chegaram a um estado final 16 s depois de o broker voltar.

Situação final:
- Estado das reservas: CONCLUIDA: 10
- Outbox pendente: 0
- Assentos do evento: {'VENDIDO': 10}
- Cobranças: APROVADO: 10

- **OK**: as 10 compras foram concluídas depois que o broker voltou
- **OK**: o Outbox foi esvaziado (nenhum comando perdido)
- **OK**: os 10 assentos estão VENDIDO
- **OK**: exatamente uma cobrança aprovada por compra (sem cobrança duplicada)

## Cenário 2 — Serviço de Pagamentos fora do ar

Objetivo: erro controlado em menos de 1 s, Circuit Breaker aberto, assento preservado e tentativa incerta resolvida pela SAGA quando o serviço volta (ADR-002). 8 compras.

Evento 2: 8 reservas em AGUARDANDO_PAGAMENTO (assentos RESERVADO).
`docker compose stop pagamento-service` às 22:52:50 UTC.

| # | HTTP | tempo | status | estado |
|---|------|-------|--------|--------|
| 1 | 202 | 517 ms | PAGAMENTO_EM_PROCESSAMENTO | PROCESSANDO_PAGAMENTO |
| 2 | 202 | 517 ms | PAGAMENTO_EM_PROCESSAMENTO | PROCESSANDO_PAGAMENTO |
| 3 | 202 | 520 ms | PAGAMENTO_EM_PROCESSAMENTO | PROCESSANDO_PAGAMENTO |
| 4 | 202 | 520 ms | PAGAMENTO_EM_PROCESSAMENTO | PROCESSANDO_PAGAMENTO |
| 5 | 202 | 523 ms | PAGAMENTO_EM_PROCESSAMENTO | PROCESSANDO_PAGAMENTO |
| 6 | 202 | 24 ms | PAGAMENTO_EM_PROCESSAMENTO | PROCESSANDO_PAGAMENTO |
| 7 | 202 | 15 ms | PAGAMENTO_EM_PROCESSAMENTO | PROCESSANDO_PAGAMENTO |
| 8 | 202 | 17 ms | PAGAMENTO_EM_PROCESSAMENTO | PROCESSANDO_PAGAMENTO |

Tempo de resposta com Pagamentos fora: mín 15 ms · média 332 ms · máx 523 ms.
Logs do Serviço de Reservas: 8 fallback(s), 3 chamada(s) barrada(s) pelo Circuit Breaker aberto.

```
ticketflow_reserva  | 2026-12-09T22:52:53.525Z  WARN 1 --- [reserva-service] [io-8083-exec-10] b.e.r.client.impl.PagamentoClientImpl    : Fallback acionado para pagamento 7b540c09-4f75-3c40-bc56-3577a7b22d59:1 (motivo: CircuitBreaker 'pagamentoClient' is OPEN and does not permit further calls)
```
Assentos do evento com Pagamentos fora: {'RESERVADO': 8}

- **OK**: todas as tentativas receberam 202 (erro controlado, sem 5xx)
- **OK**: cada resposta levou menos de 1 s
- **OK**: o Circuit Breaker abriu e passou a barrar chamadas sem esperar o serviço
- **OK**: os assentos continuam reservados para os compradores

`docker compose start pagamento-service` às 22:52:56 UTC. Aguardando o SagaScheduler (ciclo de 30 s) resolver as tentativas incertas...
Tentativas resolvidas 37 s depois de o serviço voltar.
- Estado das reservas: AGUARDANDO_PAGAMENTO: 8
- Registros no Serviço de Pagamentos: ANULADA: 8

- **OK**: a SAGA anulou as tentativas incertas e devolveu as compras para AGUARDANDO_PAGAMENTO
- **OK**: nenhuma cobrança feita enquanto o serviço estava fora

Novo pedido de pagamento (nova Idempotency-Key) com o serviço de volta:
- Códigos HTTP: 200: 8
- Estado das reservas: CONCLUIDA: 8
- Registros no Serviço de Pagamentos: ANULADA: 8, APROVADO: 8
- Assentos do evento: {'VENDIDO': 8}

- **OK**: as compras foram concluídas no novo pagamento
- **OK**: exatamente uma cobrança aprovada por compra
- **OK**: os 8 assentos estão VENDIDO

## Resumo

Todos os critérios foram atendidos.
