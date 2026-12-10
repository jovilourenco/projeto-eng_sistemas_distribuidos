# Projeto Final: Engenharia de Sistemas Distribuídos

## Equipe

| Integrante | GitHub |
| :--- | :--- |
| Herick de Lima Carneiro | [herickcarneiro](https://github.com/herickcarneiro) |
| João Lucas Félix de Macena | [Joao-lucas-felix](https://github.com/Joao-lucas-felix) |
| João Victor Lourenço da Silva | [jovilourenco](https://github.com/jovilourenco) |
| Leandeson Pinheiro Santos de Araújo | [LeandPin](https://github.com/LeandPin) |
| Luana de Méro Omena | [Luanamero](https://github.com/Luanamero) |
| Luerson de Albuquerque Silva Filho | [Luerson](https://github.com/Luerson) |

## Tema Escolhido

**TicketFlow: Plataforma Distribuída de Venda de Ingressos com Reserva de Assentos.** O tema é "venda de ingressos com reserva de assentos", um dos disponibilizados na descrição do projeto final.

O TicketFlow trata do momento de abertura de vendas de um evento, quando milhares de pessoas disputam os mesmos assentos ao mesmo tempo. Sem o devido controle, o sistema pode vender um assento mais de uma vez, cobrar em dobro quando o cliente repete o clique ou a rede falha, e deixar dados inconsistentes se um serviço cair no meio da compra.

A solução é uma arquitetura de microsserviços com foco em **segurança** e **confiabilidade**. A [proposta do projeto](docs/Proposta%20para%20Projeto%20Final%20-%20Eng.%20Sist.%20Distribu%C3%ADdos-2.pdf) define as metas a seguir, que ainda serão verificadas com os testes de carga e resiliência previstos nela:

- nenhum assento vendido em duplicidade com 500 usuários simultâneos;
- nenhuma cobrança duplicada em requisições repetidas com a mesma chave de idempotência;
- liberação automática de reservas não pagas em até 10 minutos;
- latência p95 da reserva abaixo de 300 ms com 200 requisições por segundo;
- erro controlado em menos de 1 segundo quando o Serviço de Pagamentos estiver indisponível;
- nenhum evento perdido ao derrubar um serviço durante a publicação de mensagens;
- compensação em 100% das reservas cujo pagamento falhar.

## Estrutura do Projeto

```text
.
├── evento-assento-service/   # Catálogo de eventos e estados dos assentos
├── reserva-service/          # Reserva de ingressos e orquestração da SAGA de compra
├── pagamento-service/        # Pagamento simulado, com idempotência
├── docs/                     # Proposta, ADRs, diagramas, documentação e slides
├── .github/workflows/ci.yml  # Build, testes e análise no SonarQube Cloud
├── docker-compose.yml        # Infraestrutura local
├── init.sql                  # Criação dos bancos lógicos de cada serviço
└── .env.example              # Modelo das variáveis de ambiente
```

Cada serviço tem o seu próprio banco lógico, com migrações gerenciadas por **Flyway** e mapeamento de objetos com **MapStruct**.

### Situação dos serviços

A arquitetura descreve o sistema completo planejado. A implementação ainda está em andamento:

| Serviço | Situação |
| :--- | :--- |
| Eventos e Assentos | Eventos e assentos implementados; os assentos têm testes de integração. A participação na SAGA pelo RabbitMQ está no PR [#40](https://github.com/jovilourenco/projeto-eng_sistemas_distribuidos/pull/40). |
| Reservas | Estrutura inicial. Ingressos e trava no Redis estão em andamento nas issues [#12](https://github.com/jovilourenco/projeto-eng_sistemas_distribuidos/issues/12), [#28](https://github.com/jovilourenco/projeto-eng_sistemas_distribuidos/issues/28) e [#34](https://github.com/jovilourenco/projeto-eng_sistemas_distribuidos/issues/34). |
| Pagamentos | Estrutura inicial. |
| API Gateway | Implementado: roteamento, validação do JWT do Keycloak e rate limit por usuário. |
| Notificações | Planejado; a pasta do serviço ainda não existe, mas o banco `notificacao_db` já é criado. |

## Arquitetura

Os diagramas mostram a arquitetura proposta do TicketFlow em dois níveis. O nível 1 apresenta as pessoas e o provedor de identidade que se relacionam com o sistema. O nível 2 detalha os serviços e a infraestrutura. Os quatro bancos lógicos do nível 2 compartilham uma instância PostgreSQL, conforme [docker-compose.yml](docker-compose.yml) e [init.sql](init.sql).

### Nível 1: Contexto

![Diagrama de contexto do TicketFlow](docs/arquitetura/c4-nivel1.png)

[Fonte editável no draw.io](docs/arquitetura/c4-nivel1.drawio)

### Nível 2: Containers

![Diagrama de containers do TicketFlow](docs/arquitetura/c4-nivel2.png)

[Fonte editável no draw.io](docs/arquitetura/c4-nivel2.drawio)

### Decisões arquiteturais

| ADR | Decisão |
| :--- | :--- |
| [ADR-001: Broker de mensagens](docs/adr/ADR-001-broker-de-mensagens.md) | RabbitMQ, com filas duráveis, mensagens persistentes e filas de mensagens mortas. |
| [ADR-002: Coordenação da SAGA de compra](docs/adr/ADR-002-saga-orquestrada-pelo-servico-de-reservas.md) | SAGA orquestrada pelo Serviço de Reservas; pagamento por HTTP com Circuit Breaker e chave de idempotência. |
| [ADR-003: Fonte da verdade do status do assento](docs/adr/ADR-003-fonte-da-verdade-do-status-do-assento.md) | PostgreSQL do Serviço de Eventos e Assentos como fonte da verdade; Redis apenas como filtro de entrada. |

O [índice de ADRs](docs/adr/README.md) traz também o modelo e os próximos ADRs previstos.

## Documentação

| Documento | Conteúdo |
| :--- | :--- |
| [Proposta do projeto](docs/Proposta%20para%20Projeto%20Final%20-%20Eng.%20Sist.%20Distribu%C3%ADdos-2.pdf) | Tema, critérios de sucesso e plano de testes |
| [Stack tecnológica](docs/stack.md) | Tecnologias usadas e por que foram escolhidas |
| [Padrões arquiteturais](docs/padroes.md) | Onde cada padrão é aplicado e qual problema resolve |
| [Responsabilidades](docs/responsabilidades.md) | Divisão de tarefas da equipe |
| [Contrato de mensagens](docs/mensageria.md) | Topologia no RabbitMQ e mensagens da SAGA |
| [Slides da apresentação](docs/slides/) | Apresentação da Entrega 2, em preparação na issue [#19](https://github.com/jovilourenco/projeto-eng_sistemas_distribuidos/issues/19) |

## Executando o Ambiente Local

**Pré-requisitos:** Docker com Docker Compose. Para rodar os serviços fora do Docker ou os testes, também JDK 17 e Maven.

### 1. Ambiente completo

Crie o arquivo `.env` a partir do modelo e preencha os valores:

```bash
cp .env.example .env
```

Depois, suba a infraestrutura e os serviços (a primeira vez demora, pois compila cada serviço):

```bash
docker compose up -d --build
docker compose ps
```

| Serviço | Endereço no computador |
| :--- | :--- |
| **API Gateway (ponto de entrada)** | <http://localhost:8080> |
| Eventos e Assentos | <http://localhost:8081> |
| Pagamentos | <http://localhost:8082> |
| Reservas | <http://localhost:8083> |
| Keycloak | <http://localhost:8180> |
| PostgreSQL | `localhost:5432` (configurável por `POSTGRES_PORT`) |
| Redis | `localhost:6379` |
| RabbitMQ | `localhost:5672`; painel em <http://localhost:15672> |

Os clientes devem usar o API Gateway; as portas dos serviços ficam expostas para desenvolvimento.

Para o kit de avaliação, use um prazo de pagamento curto:

```bash
RESERVA_PRAZO_PAGAMENTO=20s RESERVA_EXPIRACAO_INTERVALO=PT2S OUTBOX_RELAY_INTERVALO_MS=1000 docker compose up -d
```

O `init.sql` só é executado quando o volume do PostgreSQL é criado. Para recriar os bancos, use `docker compose down -v`, que **apaga os dados locais**, e suba o ambiente novamente.

### 2. Um serviço fora do Docker

Suba só a infraestrutura e rode o serviço pelo Maven ou pela IDE:

```bash
docker compose up -d postgres redis rabbitmq keycloak
cd evento-assento-service
DB_PORT=5432 DB_USER=<usuario> DB_PASSWORD=<senha> RABBITMQ_USER=<usuario> RABBITMQ_PASSWORD=<senha> SERVER_PORT=8081 mvn spring-boot:run
```

Use os mesmos valores do `.env` e, em `DB_PORT`, o valor de `POSTGRES_PORT`. Não defina `DB_NAME` nesse comando: cada serviço já aponta para o próprio banco por padrão. Defina `SERVER_PORT` conforme a tabela acima.

### 3. Testes

Os testes de integração usam PostgreSQL real por meio de Testcontainers, portanto exigem o Docker em execução:

```bash
cd evento-assento-service
mvn test
```

O [pipeline de CI](.github/workflows/ci.yml) executa build, testes e análise no SonarQube Cloud para os três serviços em cada Pull Request para `main` ou `dev`.

## Como Contribuir

Abra os Pull Requests para a branch `dev`. **Todo PR deve trazer uma linha dizendo se usou IA e para quê**, inclusive quando a resposta for "não usei". Essas linhas alimentam a declaração abaixo.

### Keycloak local

O Docker Compose importa `keycloak/realm-ticketflow.json`, que configura o realm `ticketflow`, o cliente `ticketflow-api`, os papéis `USUARIO` e `GESTOR_EVENTO` e dois usuários de teste. Use `curl` ou Postman para solicitar um token no endpoint `http://localhost:8081/realms/ticketflow/protocol/openid-connect/token`.

No Postman, selecione `POST` e `Body > x-www-form-urlencoded`. Envie `grant_type=password`, `client_id=ticketflow-api`, `client_secret=ticketflow-dev-secret`, `username=usuario.teste` e `password=usuario123`.

Com `curl`:

```bash
curl -X POST http://localhost:8081/realms/ticketflow/protocol/openid-connect/token \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  -d 'grant_type=password' \
  -d 'client_id=ticketflow-api' \
  -d 'client_secret=ticketflow-dev-secret' \
  -d 'username=usuario.teste' \
  -d 'password=usuario123'
```

Para testar `GESTOR_EVENTO`, use `gestor.teste` / `gestor123`. As credenciais e o segredo são fictícios e apenas para desenvolvimento local.

O Keycloak importa o arquivo na inicialização. Se o volume `keycloak_data` já contiver o realm `ticketflow`, edições no JSON não serão reaplicadas automaticamente. Em desenvolvimento local, para recriar os dados do Keycloak a partir do arquivo atualizado, remova o volume (`docker compose down -v`) e suba o Compose novamente.

### API Gateway

O `api-gateway` (Spring Cloud Gateway, porta `8080`) encaminha `/eventos/**` para o serviço de Eventos e Assentos e `/reservas/**` e `/ingressos/**` para o serviço de Reservas. O serviço de Pagamentos não é exposto.

Envie o token do Keycloak no cabeçalho `Authorization`:

```bash
curl http://localhost:8080/eventos -H "Authorization: Bearer <access_token>"
```

- Sem token, ou com token inválido ou vencido: `401`.
- `GET` em `/eventos/**`, `/reservas/**` e `/ingressos/**`: qualquer usuário autenticado. `POST`, `PUT` e `DELETE` em `/eventos/**`: só `GESTOR_EVENTO`; com outro perfil, `403`.
- O gateway repassa o usuário aos serviços nos cabeçalhos `X-Usuario-Id` (claim `id_usuario` do token, atributo do usuário no Keycloak) e `X-Usuario-Perfil`. Os cabeçalhos enviados pelo cliente são descartados.
- Rate limit por usuário no Redis (padrão: 20 requisições por segundo, rajada de 40, configuráveis por `GATEWAY_RATE_LIMIT_POR_SEGUNDO` e `GATEWAY_RATE_LIMIT_RAJADA`). Acima do limite, `429`.

O gateway confere o `iss` do token: peça o token em `http://localhost:8180`, que é o endereço configurado em `KEYCLOAK_ISSUER_URI`.

No perfil de teste do kit de avaliação (ADR-006), suba com `GATEWAY_AUTENTICACAO_HABILITADA=false`: o gateway não exige token e repassa os cabeçalhos `X-Usuario-*` enviados pelo kit.

---

## Apresentação (Entrega 2)
- [Slides da Apresentação (PDF)](./docs/slides/TicketFlow.pdf)

## Declaração Obrigatória: Ferramentas de IA utilizadas

Esta seção compila as declarações de uso de IA feitas nas descrições dos Pull Requests que as trazem.

* **Ferramentas utilizadas:**
  * Claude;
  * Claude Code (Anthropic);
  * Codex, da OpenAI, com o modelo GPT-6 Sol utilizado na estilização visual dos diagramas;
  * Codex, da OpenAI, na configuração do realm Keycloak da issue;
  * DeepSeek.

* **Em quais partes do trabalho a IA atuou:** a IA foi utilizada para:
  * alterar o compose com o Keycloak, adicionar os healthchecks e depurar o conflito de porta;
  * configurar o realm `ticketflow`, seus papéis e usuários de teste, importá-lo pelo Docker Compose e documentar testes com `curl` e Postman;
  * diagnosticar o erro de build e sugerir e orientar a correção;
  * estruturar migração, entidade, camadas e testes;
  * leitura e síntese dos materiais do repositório, criação dos arquivos draw.io e exportação dos PNGs, atualização das referências no README, revisão da descrição do PR e integração com o GitHub para criar o PR, que foi posteriormente revisado;
  * estruturar e formatar `stack.md`, `padroes.md` e `responsabilidades.md` com base no PDF do projeto e na issue #18, e cruzar os dados textuais com os prints do GitHub para mapear as issues de cada integrante na tabela de responsabilidades;
  * levantamento das alternativas e análise comparativa, e redação dos ADRs a partir das decisões tomadas pela autora em sessões de perguntas e respostas (prós e contras de cada opção);
  * revisão do desenho por agentes avaliadores, que procuraram cenários de falha sem tratamento e lacunas em relação à proposta;
  * implementação do listener, do repositório, da configuração do RabbitMQ e dos testes, a partir dos ADRs, e redação do `docs/mensageria.md`;
  * revisão do código por agentes avaliadores (correção e qualidade), cujas sugestões foram aplicadas depois de verificadas.

* **Como a IA foi orientada:**
  * recebeu o pedido de representar os níveis de contexto e containers, incluir os componentes indicados, rotular cada seta e usar a proposta do projeto como referência principal;
  * durante a revisão, foi orientada a manter abstrata a integração com o Keycloak, mostrar a entrega da notificação ao usuário e atribuir ao Serviço de Reservas a compensação; os fluxos de pagamento, assentos e notificações foram ajustados conforme as decisões comunicadas para os ADRs;
  * foi orientada a manter o tom técnico de sistemas distribuídos, garantindo tabelas precisas e sem a invenção de informações;
  * escrever os ADRs como documentos anteriores à implementação, sem justificar escolhas pelo código existente e sem referências bibliográficas (a referência são os slides da disciplina); cada decisão foi escolhida pela autora;
  * seguir os ADRs 001 a 003 e o padrão de código existente no serviço, com a regra "simples, mas seguro", e limitar o escopo ao texto da issue, separando o que não é necessário para a Entrega 2.
  * seguir os critérios da issue #65 para configurar o realm, o cliente, os papéis, os usuários de teste e as instruções para obter tokens;

* **Avaliação do uso da IA:**
  * os arquivos draw.io foram validados como XML, os PNGs foram abertos e inspecionados visualmente, e `git diff --check` não apontou problemas de formatação;
  * a lógica, as conexões, os nomes e as inferências dos diagramas foram revisados à luz do PDF da proposta; foram corrigidos pontos que o modelo havia interpretado de forma inadequada e foi conferida a representação das decisões arquiteturais no nível 2;
  * as decisões e as correções apontadas pelos avaliadores foram lidas e validadas pela autora antes da abertura do PR;
  * o código foi testado e revisado antes da abertura do PR; os revisores não encontraram erros de correção, e os ajustes aplicados foram de robustez (fila de mensagens mortas, fuso horário de `reservado_em`) e de simplificação.
  * o usuário validou a importação do realm, obteve um token com `curl` e confirmou nele o papel `USUARIO`.
