# Trade-offs da arquitetura

Este documento reúne os principais trade-offs do TicketFlow: o que cada escolha trouxe, do que a equipe abriu mão e por que a troca foi aceita. As decisões em si, com as alternativas avaliadas, estão nos ADRs (`docs/adr/`). Aqui elas aparecem lado a lado, agrupadas pelas áreas técnicas da disciplina, com a evidência de cada uma nos testes.

Os números citados vêm de três fontes:

- **Kit de avaliação** (`docs/testes/resultados-kit.md`): 6 cenários de carga e consistência, perfil `leve`, em 09/12/2026.
- **Testes de resiliência** (`docs/testes/resultados-resiliencia.md`): broker e Serviço de Pagamentos derrubados durante as compras, em 09/12/2026.
- **Testes automatizados** dos serviços (JUnit e Testcontainers), executados no CI a cada PR.

O critério que orientou todas as escolhas é o da proposta: **correção primeiro** (nenhum assento vendido duas vezes, nenhuma cobrança duplicada, nenhum evento perdido), **depois desempenho**, e **simplicidade** compatível com uma equipe de seis pessoas em um semestre.

## Resumo

Os números da tabela são os das seções abaixo, onde cada trade-off é detalhado.

| # | Escolha | Ganho | Custo aceito | ADR |
| :--- | :--- | :--- | :--- | :--- |
| 1 | SAGA com consistência eventual | Serviços independentes, sem transação distribuída | Estados intermediários visíveis; a compra leva de 1 a ~19 s para terminar (p95, sem e com carga) | 002 |
| 2 | SAGA orquestrada no Serviço de Reservas | Fluxo e compensação em um só lugar | Reservas vira o componente mais crítico | 002 |
| 3 | RabbitMQ em vez de Kafka | Filas com confirmação e mensagens mortas no broker | Sem histórico para reprocessar | 001 |
| 4 | Entrega "pelo menos uma vez" | Nenhuma mensagem perdida | Todo consumidor precisa ser idempotente | 001, 003, 004 |
| 5 | Outbox com consulta periódica | Sem dupla escrita e sem infraestrutura extra (CDC) | Atraso de até um intervalo; uma mensagem travada segura as seguintes | 004 |
| 6 | Pagamento síncrono com Circuit Breaker | O usuário recebe o resultado na hora | Fluxo híbrido, com dois tipos de falha | 002 |
| 7 | "Consultar ou anular" em vez de repetir a cobrança | Nunca cobra duas vezes | O assento fica preso enquanto a dúvida não é esclarecida | 002 |
| 9 | PostgreSQL como fonte da verdade, Redis como filtro | Correção não depende do Redis; pico absorvido | Dois mecanismos que podem divergir por um tempo | 003 |
| 10 | Escrita condicional em vez de bloqueios | Uma instrução, sem abortos, sob disputa alta | Parte da regra fica no SQL | 003 |
| 13 | Uma instância por serviço | Ordem garantida e operação simples | Sem escala horizontal nem alta disponibilidade | 004 |
| 14 | Bancos lógicos numa só instância PostgreSQL | Dados separados por serviço, ambiente leve | Os serviços dividem recursos e falham juntos | — |
| 16 | JWT validado só no gateway | Segurança centralizada, serviços simples | Os serviços confiam nos cabeçalhos do gateway | 005 |
| 19 | Docker Compose em um único host | Ambiente completo com um comando | Sem alta disponibilidade nem estratégia de implantação gradual | — |

## Confiabilidade

### 1. Consistência eventual com SAGA

**Escolha.** A compra altera três bancos (Reservas, Pagamentos e Eventos e Assentos). Em vez de uma transação distribuída (*two-phase commit*), cada passo é uma transação local, e uma falha dispara a compensação, que libera o assento (ADR-002).

**Ganho.** Nenhum serviço fica travado esperando o outro, e cada um mantém o próprio banco. Com o broker fora do ar, a API continuou aceitando reservas e pedidos de pagamento, sem nenhum erro 5xx (teste de resiliência, cenário 1).

**Custo aceito.** O sistema passa por estados intermediários visíveis:
- a resposta da reserva chega antes de o assento estar reservado no banco, e o cliente acompanha a compra consultando-a;
- a listagem pode mostrar um assento como `DISPONIVEL` por alguns instantes depois de ele já ter sido travado por outra compra (ADR-003);
- a reserva confirmada ao cliente (`CONFIRMANDO`) vira venda no banco de assentos cerca de 1 s depois.

No kit, reservar e pagar respondem com p95 de até 30 ms. O fluxo completo, medido pelo kit do pedido de reserva até a compra aparecer como confirmada (consultando a cada 250 ms), é bem mais longo: p95 de 1,3 s na corrida, mas de 18,6 s na carga contínua e de 19,4 s no pico. O salto sob carga mostra que o gargalo está no caminho assíncrono, e não nas respostas da API: as mensagens passam por um relay que publica uma de cada vez e por consumidores que também processam uma de cada vez (trade-offs 5 e 13). O custo da consistência eventual é a compra levar de um a vários segundos para terminar.

**Por que vale.** Uma transação distribuída exigiria que os três bancos participassem de cada compra e travaria a compra inteira quando qualquer um estivesse fora. As invariantes do kit, que conferem o estado *final*, foram todas atendidas nos seis cenários.

### 2. Orquestração no Serviço de Reservas

**Escolha.** Um orquestrador dentro do Serviço de Reservas conduz a compra por uma máquina de estados explícita, em vez de cada serviço reagir aos eventos dos outros (coreografia) (ADR-002).

**Ganho.** Todos os caminhos que levam à compensação (pagamento recusado, prazo vencido, cancelamento, assento indisponível) passam pelo mesmo ponto, e o estado de cada compra está em um único registro. No kit, os cenários de compensação (400 pagamentos recusados) e de expiração (400 reservas sem pagamento) terminaram com todos os assentos liberados.

**Custo aceito.** O Serviço de Reservas concentra a coordenação e é o componente mais crítico: se ele parar, nenhuma compra avança. A comunicação também ficou híbrida, síncrona com Pagamentos e assíncrona com Eventos e Assentos.

**Por que vale.** A proposta exige compensação em 100% dos casos. Com a coreografia, a regra "quando liberar o assento" ficaria espalhada por dois serviços, e um caso sem dono quebraria esse critério.

### 3. RabbitMQ em vez de Kafka

**Escolha.** As mensagens da SAGA são comandos ponto a ponto, que precisam ser entregues e confirmados um a um. Por isso a escolha foi o RabbitMQ (ADR-001).

**Ganho.** Mensagens persistentes e filas duráveis, confirmação individual, mensagens mortas tratadas pelo próprio broker e um único container leve no ambiente local e nos testes.

**Custo aceito.** O broker não guarda histórico. Para auditar ou reprocessar eventos passados, a fonte é a tabela `outbox_event` dos serviços.

**Por que vale.** A meta de 200 requisições por segundo está muito abaixo do ponto em que a vazão do Kafka faria diferença, e o sistema não precisa reler eventos antigos: o estado das compras fica nos bancos.

### 4. Entrega "pelo menos uma vez"

**Escolha.** O relay do Outbox só marca uma mensagem como enviada depois da confirmação do broker. Os consumidores só confirmam a mensagem depois de concluir a transação (ADR-001 e ADR-004).

**Ganho.** Nenhuma mensagem se perde. Com o RabbitMQ parado durante 10 compras, os 10 comandos ficaram guardados no Outbox. As 10 compras terminaram 16 s depois de o broker voltar, com exatamente uma cobrança cada (teste de resiliência, cenário 1).

**Custo aceito.** A mesma mensagem pode chegar mais de uma vez, então todo consumidor precisa ser idempotente. Nos comandos de assento, a idempotência vem do registro da compra dona do assento (`id_compra`), sem tabela extra (ADR-003).

**Por que vale.** A entrega "exatamente uma vez" não existe entre um broker e um banco relacional sem um mecanismo extra. A idempotência seria necessária de qualquer forma, e com ela a repetição se torna inofensiva.

### 5. Outbox com consulta periódica

**Escolha.** A mensagem é gravada na mesma transação que o estado da compra. Uma rotina agendada lê as pendentes e as publica em ordem, parando na primeira falha (ADR-004).

**Ganho.** Não há dupla escrita: a mensagem só existe se a compra existir. A solução não precisa de CDC (Debezium, Kafka Connect).

**Custo aceito.**
- Há um atraso de até um intervalo entre gravar e publicar: 5 s no padrão e 1 s nos testes de carga.
- Uma mensagem que nunca é confirmada, por exemplo por falta de fila, segura as seguintes até o problema ser corrigido. Isso aconteceu na integração: o evento `compra.concluida` não tinha fila, e o relay parou, até a fila ser declarada (`docs/issue-50-integracao-pendente.md`).
- A tabela `outbox_event` cresce sem limite, porque não há rotina de limpeza.

**Por que vale.** A ordem entre comandos da mesma compra (um `assento.liberar` nunca passa à frente do `assento.reservar`) vale mais que a vazão do relay. Para a carga do projeto, o atraso é absorvido pelo prazo de pagamento de 9 minutos.

### 6. Pagamento síncrono com Circuit Breaker

**Escolha.** O Serviço de Reservas chama o Serviço de Pagamentos por HTTP, com Circuit Breaker (Resilience4j) e chave de idempotência. É a única exceção ao uso de mensagens entre os serviços (ADR-002).

**Ganho.** O usuário recebe o resultado do pagamento na mesma requisição. Com o serviço fora do ar, as primeiras chamadas esperaram o tempo limite de conexão (cerca de 520 ms). Depois de 5 falhas, o Circuit Breaker abriu, e as respostas caíram para cerca de 20 ms, sem esperar o serviço. Todas vieram em menos de 1 s, sem 5xx, e os assentos continuaram reservados (teste de resiliência, cenário 2).

**Custo aceito.** A equipe precisa tratar falhas síncronas, como tempo esgotado e conexão recusada, além das assíncronas.

**Tempo limite.** O ADR-002 previa um prazo total de 700 ms para a chamada. O kit do professor, porém, tem o cenário `ATRASAR`, em que o pagamento simulado leva 3 s e precisa ser aceito (ADR-006). Por isso o tempo de leitura configurado é de 5 s (`pagamento.client.read-timeout`). A consequência:
- com o Serviço de Pagamentos **fora do ar**, a conexão falha em até 500 ms e o Circuit Breaker abre, e o erro controlado chega em menos de 1 s, como pede a proposta;
- com o serviço **lento, mas no ar**, a resposta ao usuário pode levar até 5 s antes de virar "resultado desconhecido".

### 7. "Consultar ou anular" em vez de repetir a cobrança

**Escolha.** Quando não se sabe se a cobrança aconteceu (tempo esgotado, conexão interrompida, serviço fora), a SAGA não repete a cobrança. Uma rotina chama a operação `resolver` do Serviço de Pagamentos, que devolve a cobrança existente ou anula a chave para sempre (ADR-002).

**Ganho.** Nenhuma combinação de falhas gera cobrança duplicada nem libera o assento de quem pagou. No teste com o Serviço de Pagamentos fora, as 8 tentativas foram anuladas quando ele voltou. O novo pagamento gerou exatamente uma cobrança por compra.

**Custo aceito.**
- Enquanto a dúvida não é esclarecida, o assento continua reservado, mesmo além do prazo, e o usuário não pode repetir o pagamento. No teste, a resolução levou 37 s depois de o serviço voltar, porque a rotina roda a cada 30 s.
- O ADR-002 previa responder 503 e devolver a compra imediatamente para `AGUARDANDO_PAGAMENTO` quando a requisição *certamente* não chegou ao Serviço de Pagamentos, como na conexão recusada. Na implementação, o cliente HTTP trata toda indisponibilidade (conexão que falha, tempo esgotado ou Circuit Breaker aberto) como resultado desconhecido: o usuário recebe 202 ("processando"), e a compra só volta a aceitar pagamento depois do `resolver`. É um único caminho de recuperação, mais simples e sempre seguro, em troca de alguns segundos de espera a mais nesse caso.

**Por que vale.** Repetir a cobrança poderia cobrar o cliente duas vezes, ou cobrar muito depois do prazo, sem ele presente. Cobrança indevida é o erro mais grave do sistema.

### 8. Mensagens mortas e intervenção manual

**Escolha.** Mensagens que falham repetidamente vão para uma fila de mensagens mortas. Respostas que só ocorrem se uma garantia for violada (`assento.venda_recusada` e `assento.liberacao_recusada`) marcam a compra para intervenção manual, em vez de seguir para um estado possivelmente errado (ADR-001 e ADR-002).

**Ganho.** Uma falha persistente não é reprocessada sem fim nem descartada sem aviso.

**Custo aceito.**
- Essas filas e compras dependem de acompanhamento humano. Não há painel nem alerta automático além dos logs e do painel do RabbitMQ.
- A reconciliação prevista no ADR-003 (o Serviço de Eventos e Assentos procurar assentos reservados há mais de 15 minutos e pedir uma verificação com `assento.verificar`) **não foi implementada, por decisão da equipe**. Os outros mecanismos da SAGA já cobrem quase todos os casos que ela trataria:
  - uma compra parada em `COMPENSANDO` tem o `assento.liberar` reenviado pela rotina de verificação de pendências (ADR-002);
  - uma resposta `assento.reservado` atrasada, que chega a uma compra em compensação ou já cancelada, faz o orquestrador reenviar `assento.liberar` (ADR-002);
  - o consumidor de comandos processa uma mensagem por vez, o que torna raros os comandos fora de ordem.

  Fica descoberto um único caso: um `assento.liberar` que falhe nas três tentativas do consumidor e vá para a fila de mensagens mortas. O assento então fica `RESERVADO` até alguém intervir, reenviando a mensagem ou liberando o assento manualmente. O caso não ocorreu em nenhum teste (kit de avaliação e testes de resiliência). Implementar a reconciliação exigiria um contrato de mensagem novo e mudanças nos dois serviços da SAGA às vésperas da entrega, com risco maior que o ganho. Ela fica como melhoria futura.

## Desempenho

### 9. PostgreSQL como fonte da verdade, Redis como filtro de entrada

**Escolha.** O status do assento no banco do Serviço de Eventos e Assentos é o que vale. Antes de criar a compra, o Serviço de Reservas tenta uma trava no Redis (`SET NX` com validade igual ao prazo de pagamento), que recusa os concorrentes com 409 (ADR-003).

**Ganho.**
- O pico de disputa é absorvido em milissegundos, antes de qualquer compra ser criada. Na corrida do kit, 500 clientes disputaram 50 assentos: 4.955 pedidos receberam 409 em 1,5 s, e exatamente 50 assentos foram vendidos.
- A garantia contra venda dupla não depende do Redis: se a trava expirar ou se perder, o banco recusa a segunda reserva.

**Custo aceito.**
- Há dois mecanismos que podem divergir por um tempo. Uma trava órfã (o serviço caiu entre travar e gravar) bloqueia o assento até expirar, embora ele apareça `DISPONIVEL`.
- Com o Redis fora, o sistema continua correto, mas cada tentativa concorrente vira uma compra que depois é cancelada, com mais carga no banco.
- O Redis roda com a configuração padrão de persistência (só *snapshots* periódicos, sem AOF). Ao reiniciar, as travas criadas depois do último *snapshot* se perdem, o que é aceitável justamente porque elas não são a garantia.

### 10. Escrita condicional em vez de bloqueios

**Escolha.** Toda mudança de status do assento é um único `UPDATE ... WHERE` que confere o estado esperado e a compra dona (*compare-and-set*), em vez de `SELECT ... FOR UPDATE`, versão otimista ou isolamento `SERIALIZABLE` (ADR-003).

**Ganho.** Sob disputa alta sobre a mesma linha, a transação perdedora espera pouco e recebe "0 linhas alteradas", sem exceção nem nova tentativa. A mesma instrução torna o comando idempotente.

**Custo aceito.** Parte da regra de negócio fica nas condições SQL. Isso exige concentrar as instruções em um repositório e cobri-las com testes de integração com banco real.

### 11. Reserva assíncrona

**Escolha.** `POST /reservas` grava a compra e a mensagem no Outbox numa transação local e responde, sem esperar o Serviço de Eventos e Assentos (ADR-002 e ADR-006).

**Ganho.** O p95 da reserva ficou entre 2,9 e 21,3 ms nos seis cenários do kit, muito abaixo da meta de 300 ms, com até 3.541 requisições por segundo na corrida.

**Custo aceito.** O cliente precisa consultar a compra (`GET /reservas/{id}`) para saber quando ela foi confirmada. Não há notificação em tempo real (WebSocket ou *push*).

### 12. Expiração por rotina agendada

**Escolha.** Uma rotina a cada 30 s expira as compras com prazo vencido. Isso substitui a mensagem atrasada no RabbitMQ e as notificações de expiração do Redis (ADR-002).

**Ganho.** Um único mecanismo, que não perde disparos: se o serviço estiver fora, a rotina pega as compras vencidas quando ele voltar.

**Custo aceito.** A expiração tem precisão de até 30 s. Por isso o prazo de pagamento é de 9 minutos, e não de 10: sobra margem para cumprir a meta de liberar o assento em até 10 minutos.

## Escalabilidade

### 13. Uma instância por serviço

**Escolha.** Cada serviço roda em uma instância, e o relay do Outbox é único por serviço (ADR-004).

**Ganho.** A ordem das mensagens de cada compra é garantida sem particionamento, e não há disputa entre publicadores. As rotinas agendadas (expiração, reenvio e resolução de pagamentos) são protegidas por controle otimista de concorrência: se duas rodarem ao mesmo tempo, só a primeira tem efeito (ADR-002).

**Custo aceito.** Não há escala horizontal nem tolerância à queda de uma instância. Para escalar o relay, seria preciso bloquear linhas (`SELECT ... FOR UPDATE SKIP LOCKED`) e particionar por compra, para manter a ordem.

**Por que vale.** A API dos serviços e o gateway não guardam estado em memória (o estado está no PostgreSQL e no Redis), então essa parte já pode ganhar mais instâncias. O que limita a escala são os pontos que dependem de ordem: o relay do Outbox e os consumidores de mensagens. Escalá-los exige o particionamento descrito acima. Os testes atingiram a meta de latência da reserva com uma instância de cada, então a escala horizontal ficou como evolução, e não como requisito.

### 14. Um banco por serviço, numa só instância PostgreSQL

**Escolha.** Cada serviço tem o próprio banco lógico (`evento_assento_db`, `reserva_db`, `pagamento_db` e `notificacao_db`), e não há chave estrangeira nem consulta entre eles. Os quatro bancos ficam numa única instância PostgreSQL (`init.sql`).

**Ganho.** Cada serviço é dono dos próprios dados e evolui o esquema com as próprias migrações (Flyway), e o ambiente local continua leve.

**Custo aceito.** Os serviços dividem CPU, memória e conexões da mesma instância, e uma queda do PostgreSQL derruba todos. Em produção, cada banco iria para uma instância própria, sem mudança no código.

### 15. O mesmo Redis para travas e rate limiting

**Escolha.** O gateway (PR #81) usa no *rate limiting* o mesmo Redis que guarda as travas de assento, com prefixos de chave diferentes (ADR-005).

**Ganho.** Um componente a menos no ambiente.

**Custo aceito.** Uma falha ou sobrecarga do Redis afeta as duas funções ao mesmo tempo. Separar as instâncias (*Bulkhead*) fica como melhoria.

## Segurança

### 16. JWT validado só no gateway

**Escolha.** O gateway (PR #81) valida o token do Keycloak pela assinatura, sem consultar o Keycloak a cada requisição. Ele autoriza por rota e repassa o usuário aos serviços nos cabeçalhos `X-Usuario-Id` e `X-Usuario-Perfil`, descartando os que o cliente enviar. Os serviços conferem o dono de cada reserva (ADR-005).

**Ganho.** A segurança fica num só lugar, os serviços não dependem do Keycloak, e a validação local não acrescenta latência.

**Custo aceito.**
- Os serviços confiam nos cabeçalhos. Quem alcançar um serviço diretamente pode se passar por outro usuário. No Docker Compose, as portas dos serviços ficam abertas apenas para desenvolvimento, e só o gateway deve ser exposto. Validar o token também em cada serviço (*Zero Trust*) fica como melhoria.
- Um token continua válido até expirar, mesmo que o usuário seja desativado. Os tokens duram 5 minutos.

### 17. Perfil de teste sem autenticação

**Escolha.** O kit do professor não se autentica. No perfil de teste, o usuário vai em cabeçalhos, e o gateway pode rodar com a autenticação desligada (ADR-005 e ADR-006).

**Ganho.** O kit mede o sistema sem precisar de alterações para obter tokens, e o código de produção continua o mesmo.

**Custo aceito.** Os testes de carga não exercitam a segurança. A segurança tem testes próprios: 401, 403 e 429 nos testes do gateway. Os resultados do kit foram medidos com o kit chamando os serviços diretamente, sem passar pelo gateway.

### 18. Segredos em variáveis de ambiente

**Escolha.** Senhas e segredos ficam em `.env`, que não vai para o repositório (só o `.env.example`). O realm do Keycloak versionado contém apenas usuários e segredo fictícios de desenvolvimento.

**Ganho.** Configuração simples, igual em todas as máquinas da equipe.

**Custo aceito.** Não há cofre de segredos (Vault ou similar) nem rotação de credenciais.

## Implantação e operação

### 19. Docker Compose em um único host

**Escolha.** Todo o sistema (serviços, PostgreSQL, Redis, RabbitMQ e Keycloak) sobe com um `docker compose up`. Os containers rodam sem root e com *healthcheck*. O CI (GitHub Actions) compila, testa e mede a cobertura (SonarCloud) a cada PR, e o Trivy procura vulnerabilidades nas dependências, segredos expostos e más práticas de configuração no repositório.

**Ganho.** Qualquer integrante, o professor ou o kit sobem o ambiente completo com um comando, e os testes de resiliência derrubam componentes com `docker compose stop`.

**Custo aceito.** Não há alta disponibilidade, réplicas, implantação contínua (CD) nem estratégias de implantação gradual (*rolling*, *blue-green* ou *canary*). Uma nova versão é implantada de uma vez (*big bang*).

### 20. Observabilidade mínima

**Escolha.** O diagnóstico usa os logs dos serviços, o painel do RabbitMQ, os endpoints de saúde e consultas aos bancos. Não há Prometheus, Grafana nem rastreamento distribuído.

**Ganho.** Menos componentes, e o tempo da equipe foi para a correção da SAGA e para os testes.

**Custo aceito.** Não há métricas históricas nem alertas. Acompanhar a fila de mensagens mortas ou uma compra em intervenção manual exige olhar os logs e o painel.

### 21. Escopo reduzido: notificações

**Escolha.** O Serviço de Notificações não foi implementado. A compra concluída publica `compra.concluida`, e a fila `notificacao.compra.concluida` é declarada, durável, para que o evento não se perca e não trave o relay do Outbox.

**Ganho.** O tempo foi para o fluxo de compra, que concentra os critérios de sucesso.

**Custo aceito.** As mensagens se acumulam na fila sem consumidor. Quando o serviço for criado, ele poderá consumir desde a primeira mensagem, com controle de mensagens já processadas (padrão *Inbox*), como previsto no ADR-002. Pelo mesmo motivo, o Outbox do Serviço de Pagamentos grava eventos, mas a rotina dele só os marca como processados, sem publicar no broker, porque nenhum serviço os consome hoje (ADR-004).

## Diferenças entre os ADRs e a implementação

Alguns parâmetros dos ADRs foram ajustados durante a implementação e os testes. Como um ADR aceito não é editado, as diferenças ficam registradas aqui:

| Tema | ADR | Implementação | Motivo |
| :--- | :--- | :--- | :--- |
| Rotas da compra | `/ingressos` (ADR-002) | `/reservas`, com 1 a 4 assentos por compra | Contrato do kit do professor (ADR-006) |
| Pagamento com o serviço fora do ar | 503 e retorno imediato a `AGUARDANDO_PAGAMENTO` (ADR-002) | 202 "processando", resolvido pela rotina `resolver` | Um único caminho de recuperação (trade-off 7) |
| Tempo limite da chamada de pagamento | 700 ms (ADR-002) | Conexão em 500 ms e leitura em 5 s | Cenário `ATRASAR` de 3 s do kit (trade-off 6) |
| Circuit Breaker | Janela de 20 chamadas (ADR-002) | Janela de 10 chamadas, mínimo de 5, 50% de falhas, 10 s aberto | O ADR-002 já previa ajustar esses valores nos testes |
| Reconciliação de assentos | A cada 5 min, com `assento.verificar` (ADR-003) | Não implementada | Decisão da equipe: os outros mecanismos cobrem quase todos os casos (trade-off 8) |
