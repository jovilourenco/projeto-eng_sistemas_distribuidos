# Plano de testes do TicketFlow

Este plano reúne os testes do projeto em quatro níveis. Os três primeiros rodam a cada PR no CI. O kit de avaliação e os testes de resiliência rodam sobre o `docker compose` completo, e os resultados de cada um estão nos documentos indicados.

| Nível | O que verifica | Onde roda | Resultados |
| :--- | :--- | :--- | :--- |
| Unitário | Regras de negócio isoladas (estados da SAGA, idempotência, mapeamento de status, cliente de pagamento) | `mvn verify`, CI a cada PR | CI e SonarCloud |
| Integração | Serviço com banco, Redis e RabbitMQ reais (Testcontainers): Flyway, travas, Outbox, consumidores | `mvn verify`, CI a cada PR | CI e SonarCloud |
| Carga e consistência | Os 6 cenários do kit do professor e as invariantes dele | `kit-avaliacao/executar.sh` | [resultados-kit.md](resultados-kit.md) |
| Resiliência | Comportamento com o broker e com o Serviço de Pagamentos fora do ar | `scripts/teste_resiliencia.py` | [resultados-resiliencia.md](resultados-resiliencia.md) |

## 1. Testes unitários e de integração

Cada serviço tem testes JUnit 5. Os testes de integração sobem Postgres, Redis e RabbitMQ com Testcontainers, então exercitam as migrações Flyway, as consultas condicionais e a mensageria de verdade, sem mocks de infraestrutura.

O CI (`.github/workflows/ci.yml`) roda `mvn verify` nos três serviços em paralelo, mede a cobertura com JaCoCo e envia ao SonarCloud. O critério do grupo é **cobertura de pelo menos 80% no código novo** de cada PR. O workflow `trivy-scan.yml` verifica vulnerabilidades e más práticas nos Dockerfiles.

Como rodar localmente (precisa de Docker para os Testcontainers):

```bash
cd reserva-service && ./mvnw verify   # idem para evento-assento-service e pagamento-service
```

Pontos cobertos que importam para a arquitetura:

- **Reserva concorrente**: só uma compra obtém a trava do assento no Redis; as demais recebem 409.
- **Idempotência**: a mesma `Idempotency-Key` devolve a mesma reserva ou o mesmo pagamento; a mesma chave com outro corpo é rejeitada.
- **SAGA**: transições de estado da reserva, compensação em pagamento recusado e expiração por prazo vencido.
- **Outbox**: o relay publica em ordem, para no primeiro erro e marca como processado só depois da confirmação do broker.
- **Fonte da verdade dos assentos**: os `UPDATE` condicionais por `id_compra` impedem venda dupla mesmo com mensagens repetidas (ADR-003).

## 2. Carga e consistência (kit de avaliação)

O kit do professor (k6 + verificador em Python) executa seis cenários: carga, pico, corrida, idempotência, expiração e compensação. Ao final, o verificador confere as invariantes nos bancos dos serviços. As adaptações ao TicketFlow estão em `kit-avaliacao/ALTERACOES.md` e no ADR-006.

Resultado no perfil `leve`: **todas as invariantes atendidas nos seis cenários**, sem assento vendido duas vezes e sem cobrança duplicada. Na corrida, 500 clientes disputaram 50 assentos e exatamente 50 foram vendidos. Detalhes e como reproduzir: [resultados-kit.md](resultados-kit.md).

## 3. Resiliência

Os testes derrubam dependências com o sistema recebendo compras e conferem o estado final nos bancos. O script `scripts/teste_resiliencia.py` faz tudo automaticamente e grava o relatório.

```bash
docker compose up -d --build
python3 scripts/teste_resiliencia.py
```

| Cenário | Falha injetada | Critérios de aceitação (da proposta) |
| :--- | :--- | :--- |
| Broker fora do ar | `docker compose stop rabbitmq` durante as compras | A API continua aceitando pedidos; os comandos ficam no Outbox; quando o broker volta, todas as compras terminam, **nenhum evento é perdido** e não há cobrança duplicada |
| Pagamentos fora do ar | `docker compose stop pagamento-service` no momento do pagamento | **Erro controlado em menos de 1 s** (202, sem 5xx); o Circuit Breaker abre; o assento continua reservado; quando o serviço volta, a SAGA anula a tentativa incerta e a compra pode ser paga de novo, com uma única cobrança |

Resultados: [resultados-resiliencia.md](resultados-resiliencia.md).

O teste manual de ponta a ponta feito na integração da SAGA (Pagamentos parado durante uma compra, tentativa resolvida depois) está registrado em [`docs/issue-50-integracao-pendente.md`](../issue-50-integracao-pendente.md).

## Fora do escopo

- **Notificações**: o serviço de notificações não foi implementado (o banco `notificacao_db` é criado, mas não usado), então não há testes para ele.
- **Testes em múltiplas máquinas**: todos os testes rodam em um único host com Docker Compose.
