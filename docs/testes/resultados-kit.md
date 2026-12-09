# Resultados do kit de avaliação

Execução de 09/12/2026, perfil `leve`, com o kit compartilhado do professor adaptado ao TicketFlow (`kit-avaliacao/`, alterações em `kit-avaliacao/ALTERACOES.md` e decisões no ADR-006). Ambiente: Docker Compose local, com prazo de pagamento de 20 s, expiração a cada 2 s e relay do Outbox a cada 1 s.

Como reproduzir:

```bash
RESERVA_PRAZO_PAGAMENTO=20s RESERVA_EXPIRACAO_INTERVALO=PT2S OUTBOX_RELAY_INTERVALO_MS=1000 docker compose up -d --build
cd kit-avaliacao && ./executar.sh adaptadores/grupo_01.json leve
```

## Resumo

| Cenário | O que testa | Invariantes | Requisições/s | Reservar p95 (ms) | Pagar p95 (ms) | Fluxo completo p95 (s) |
| :--- | :--- | :---: | ---: | ---: | ---: | ---: |
| carga | Carga contínua em 3 eventos | 25/25 ✅ | 322,5 | 6,8 | 4,7 | 18,6 |
| pico | Pico de acessos | 25/25 ✅ | 501,5 | 6,9 | 4,9 | 19,4 |
| corrida | 500 clientes disputando 50 assentos | 10/10 ✅ | 3541,3 | 15,5 | 30,0 | 1,3 |
| idempotencia | Requisições repetidas | 14/14 ✅ | 91,6 | 15,9 | 7,4 | 0,0 |
| expiracao | Reservas sem pagamento | 12/12 ✅ | 11,4 | 2,9 | 0,0 | 0,0 |
| compensacao | Pagamentos recusados | 13/13 ✅ | 46,6 | 21,3 | 6,2 | 0,0 |

**Leitura dos tempos.** Reservar e pagar respondem em poucos milissegundos, porque a reserva é decidida pela trava no Redis e o pagamento é processado de forma assíncrona (resposta 202). O fluxo completo inclui a espera do cliente até a SAGA terminar: comando ao Serviço de Eventos e Assentos pelo Outbox e pelo RabbitMQ, cobrança e venda dos assentos. Esse tempo maior é o custo da consistência eventual escolhida no ADR-002.

**Consistência eventual observada.** A reserva aparece como confirmada quando o pagamento é aprovado (estado `CONFIRMANDO`), e o assento passa a vendido cerca de 1 s depois. Por isso o `executar.sh` espera alguns segundos antes de verificar (ver `kit-avaliacao/ALTERACOES.md`).

Os arquivos de cada execução estão em `docs/testes/kit/` (`*.verificacao.json`, `*.resumo.json` do k6 e `comparativo.csv`).

## Detalhes por cenário

### carga

Carga contínua em 3 eventos. Duração: 399,4 s; reservas aceitas: 3076; conflitos (409): 2195; pagamentos aprovados: 2348; recusados: 728; assentos vendidos: 4300; vendas confirmadas ao cliente conferidas: 2348; taxa de erro: 0,00%.

| Invariante | Resultado | Valor |
| :--- | :---: | ---: |
| E1: nenhum assento vendido duas vezes | OK | 0 |
| E1: só assentos que existem foram vendidos | OK | 0 |
| E1: vendas dentro da capacidade | OK | 3634/20000 |
| E1: nenhuma cobrança duplicada | OK | 0 |
| E1: toda cobrança aprovada tem ingresso | OK | 0 |
| E1: todo ingresso vendido foi pago | OK | 0 |
| E1: valor cobrado igual à soma dos preços | OK | 0 |
| E1: uma reserva por chave de idempotência | OK | 0 |
| E2: nenhum assento vendido duas vezes | OK | 0 |
| E2: só assentos que existem foram vendidos | OK | 0 |
| E2: vendas dentro da capacidade | OK | 531/1200 |
| E2: nenhuma cobrança duplicada | OK | 0 |
| E2: toda cobrança aprovada tem ingresso | OK | 0 |
| E2: todo ingresso vendido foi pago | OK | 0 |
| E2: valor cobrado igual à soma dos preços | OK | 0 |
| E2: uma reserva por chave de idempotência | OK | 0 |
| E3: nenhum assento vendido duas vezes | OK | 0 |
| E3: só assentos que existem foram vendidos | OK | 0 |
| E3: vendas dentro da capacidade | OK | 135/200 |
| E3: nenhuma cobrança duplicada | OK | 0 |
| E3: toda cobrança aprovada tem ingresso | OK | 0 |
| E3: todo ingresso vendido foi pago | OK | 0 |
| E3: valor cobrado igual à soma dos preços | OK | 0 |
| E3: uma reserva por chave de idempotência | OK | 0 |
| nenhuma venda confirmada ao cliente se perdeu | OK | 0 |

### pico

Pico de acessos. Duração: 135,7 s; reservas aceitas: 1182; conflitos (409): 321; pagamentos aprovados: 802; recusados: 380; assentos vendidos: 1521; vendas confirmadas ao cliente conferidas: 802; taxa de erro: 0,00%.

| Invariante | Resultado | Valor |
| :--- | :---: | ---: |
| E1: nenhum assento vendido duas vezes | OK | 0 |
| E1: só assentos que existem foram vendidos | OK | 0 |
| E1: vendas dentro da capacidade | OK | 1182/20000 |
| E1: nenhuma cobrança duplicada | OK | 0 |
| E1: toda cobrança aprovada tem ingresso | OK | 0 |
| E1: todo ingresso vendido foi pago | OK | 0 |
| E1: valor cobrado igual à soma dos preços | OK | 0 |
| E1: uma reserva por chave de idempotência | OK | 0 |
| E2: nenhum assento vendido duas vezes | OK | 0 |
| E2: só assentos que existem foram vendidos | OK | 0 |
| E2: vendas dentro da capacidade | OK | 259/1200 |
| E2: nenhuma cobrança duplicada | OK | 0 |
| E2: toda cobrança aprovada tem ingresso | OK | 0 |
| E2: todo ingresso vendido foi pago | OK | 0 |
| E2: valor cobrado igual à soma dos preços | OK | 0 |
| E2: uma reserva por chave de idempotência | OK | 0 |
| E3: nenhum assento vendido duas vezes | OK | 0 |
| E3: só assentos que existem foram vendidos | OK | 0 |
| E3: vendas dentro da capacidade | OK | 80/200 |
| E3: nenhuma cobrança duplicada | OK | 0 |
| E3: toda cobrança aprovada tem ingresso | OK | 0 |
| E3: todo ingresso vendido foi pago | OK | 0 |
| E3: valor cobrado igual à soma dos preços | OK | 0 |
| E3: uma reserva por chave de idempotência | OK | 0 |
| nenhuma venda confirmada ao cliente se perdeu | OK | 0 |

### corrida

500 clientes disputando 50 assentos. Duração: 1,5 s; reservas aceitas: 45; conflitos (409): 4955; pagamentos aprovados: 45; recusados: 0; assentos vendidos: 50; vendas confirmadas ao cliente conferidas: 45; taxa de erro: 0,00%.

| Invariante | Resultado | Valor |
| :--- | :---: | ---: |
| E4: nenhum assento vendido duas vezes | OK | 0 |
| E4: só assentos que existem foram vendidos | OK | 0 |
| E4: vendas dentro da capacidade | OK | 50/50 |
| E4: nenhuma cobrança duplicada | OK | 0 |
| E4: toda cobrança aprovada tem ingresso | OK | 0 |
| E4: todo ingresso vendido foi pago | OK | 0 |
| E4: valor cobrado igual à soma dos preços | OK | 0 |
| E4: uma reserva por chave de idempotência | OK | 0 |
| nenhuma venda confirmada ao cliente se perdeu | OK | 0 |
| corrida: no máximo 50 assentos vendidos no E4 | OK | 50 |

### idempotencia

Requisições repetidas. Duração: 83,5 s; reservas aceitas: 400; conflitos (409): 0; pagamentos aprovados: 400; recusados: 0; assentos vendidos: 400; vendas confirmadas ao cliente conferidas: 400; taxa de erro: 0,00%.

| Invariante | Resultado | Valor |
| :--- | :---: | ---: |
| E5: nenhum assento vendido duas vezes | OK | 0 |
| E5: só assentos que existem foram vendidos | OK | 0 |
| E5: vendas dentro da capacidade | OK | 400/1200 |
| E5: nenhuma cobrança duplicada | OK | 0 |
| E5: toda cobrança aprovada tem ingresso | OK | 0 |
| E5: todo ingresso vendido foi pago | OK | 0 |
| E5: valor cobrado igual à soma dos preços | OK | 0 |
| E5: uma reserva por chave de idempotência | OK | 0 |
| nenhuma venda confirmada ao cliente se perdeu | OK | 0 |
| idempotência: no máximo 400 reservas (uma por compra) | OK | 400 |
| idempotência: no máximo 400 cobranças (uma por compra) | OK | 400 |
| idempotência: repetições devolvem a mesma reserva | OK | 0 |
| idempotência: repetição recebe a reserva original, não um conflito | OK | 0 |
| idempotência: repetições devolvem o mesmo resultado de pagamento | OK | 0 |

### expiracao

Reservas sem pagamento. Duração: 35,3 s; reservas aceitas: 400; conflitos (409): 0; pagamentos aprovados: 0; recusados: 0; assentos vendidos: 0; vendas confirmadas ao cliente conferidas: 0; taxa de erro: 0,00%.

| Invariante | Resultado | Valor |
| :--- | :---: | ---: |
| E5: nenhum assento vendido duas vezes | OK | 0 |
| E5: só assentos que existem foram vendidos | OK | 0 |
| E5: vendas dentro da capacidade | OK | 0/1200 |
| E5: nenhuma cobrança duplicada | OK | 0 |
| E5: toda cobrança aprovada tem ingresso | OK | 0 |
| E5: todo ingresso vendido foi pago | OK | 0 |
| E5: valor cobrado igual à soma dos preços | OK | 0 |
| E5: uma reserva por chave de idempotência | OK | 0 |
| nenhuma venda confirmada ao cliente se perdeu | OK | 0 |
| expiracao: nenhum assento vendido | OK | 0 |
| expiracao: nenhuma reserva ficou aberta | OK | 0 |
| expiracao: assentos voltaram a ficar disponíveis | OK | 0 |

### compensacao

Pagamentos recusados. Duração: 53,3 s; reservas aceitas: 400; conflitos (409): 0; pagamentos aprovados: 0; recusados: 400; assentos vendidos: 0; vendas confirmadas ao cliente conferidas: 0; taxa de erro: 0,00%.

| Invariante | Resultado | Valor |
| :--- | :---: | ---: |
| E5: nenhum assento vendido duas vezes | OK | 0 |
| E5: só assentos que existem foram vendidos | OK | 0 |
| E5: vendas dentro da capacidade | OK | 0/1200 |
| E5: nenhuma cobrança duplicada | OK | 0 |
| E5: toda cobrança aprovada tem ingresso | OK | 0 |
| E5: todo ingresso vendido foi pago | OK | 0 |
| E5: valor cobrado igual à soma dos preços | OK | 0 |
| E5: uma reserva por chave de idempotência | OK | 0 |
| nenhuma venda confirmada ao cliente se perdeu | OK | 0 |
| compensacao: nenhum assento vendido | OK | 0 |
| compensacao: nenhuma reserva ficou aberta | OK | 0 |
| compensacao: assentos voltaram a ficar disponíveis | OK | 0 |
| compensação: nenhuma cobrança aprovada | OK | 0 |
