# Projeto Final: Engenharia de Sistemas Distribuídos

## Equipe
1. Herick de Lima Carneiro
2. João Victor Lourenço da Silva
3. Luana de Méro Omena
4. Luerson de Albuquerque Silva Filho
5. João Lucas Félix de Macena
6. Leandeson Pinheiro Santos de Araújo

## TicketFlow

## Estrutura do Projeto (Microsserviços)
Cada serviço contará com seu próprio schema de banco de dados, com migrações gerenciadas via **Flyway**, e mapeamento de objetos utilizando **MapStruct**. A orquestração do ambiente local será feita via **Docker Compose**.

- `/api-gateway`: Ponto de entrada único para o sistema.
- `/evento-assento-service`: Serviço que gerencia eventos no sistema.
- `/reserva-service`: Serviço de reserva de assentos.
- `/pagamento-service`: Serviço que irá gerenciar/simular os pagamentos dos ingressos.

## Executando o Ambiente Local
Para subir a infraestrutura de dependências (bancos de dados, message brokers, etc):
\`\`\`bash
docker-compose up -d
\`\`\`

---

## Apresentação (Entrega 2)
- [Slides da Apresentação (PDF)](./docs/slides/TicketFlow.pdf)

## Declaração Obrigatória: Declaração do Uso  de IA

### João Victor
- **Ferramentas:** Gemini (Google).
- **Onde atuou:** Apoio na implementação dos códigos dos serviços e dos testes relacionados a esses códigos (ex.: PRs #7 e #48). Tradução e descrição de termos técnicos de documentações desatualizadas ou complexas (ex.: PRs #46 e #73).
- **Como foi orientada:** O Gemini foi utilizado com um amplo contexto sobre o projeto e de forma interativa. Durante a interação, a IA foi incentivada a apresentar alternativas e deixar a decisão à critério humano.
- **Avaliação:** As decisões, as implementações, os commits e as revisões foram feitos por mim. Usei a IA como ferramenta de consulta e apoio, revisei as sugestões e validei as opções dadas pela IA.

### Luana
- **Ferramentas:** Claude (Anthropic).
- **Onde atuou:** Esclarecimento de dúvidas na implementação do código seguindo os ADRs; configuração do RabbitMQ para a SAGA (issue #29); modelagem da compra de 1 a 4 assentos (issue #59); investigação de erros no relay do Outbox (issue #49); e sugestão de cenários de teste.
- **Como foi orientada:** As decisões e a implementação foram feitas por mim. Usei a IA como ferramenta de consulta.
- **Avaliação:** Avaliei as sugestões e validei os resultados antes de incorporar qualquer alteração.

### Herick
- **Ferramentas:** Claude Code (Anthropic).
- **Onde atuou:** Implementação e testes do gerenciamento de ingressos (issue #12 e PR #45) e do API Gateway (issue #66 e PR #81); investigação de falhas no pipeline de CI e atualização de dependências (PR #81); redação de descrições de PRs e seção do README; configuração de ambiente local.
- **Como foi orientada:** As decisões foram minhas, algumas a partir de opções apresentadas pela IA. Revisei as sugestões e validei os resultados.
- **Avaliação:** Os commits foram feitos por mim. A validação foi feita com testes locais e pelo CI.

### João Lucas
- **Ferramentas:** Codex (OpenAI).
- **Onde atuou:** Criação e atualização dos diagramas C4; integração da SAGA de reservas (issue #50) e investigação de falha no RabbitMQ; preparação e análise de testes unitários e de ponta a ponta; revisão de critérios de issues e redação de Pull Requests.
- **Como foi orientada:** Orientei as tarefas e revisei as sugestões.
- **Avaliação:** Validei os resultados antes de incorporar as alterações.

### Leandeson
- **Ferramentas:** Codex (OpenAI) e DeepSeek.
- **Onde atuou:** Implementação do realm `ticketflow`, client da API, papéis e usuários (issue #65); estruturação e redação dos slides (issue #19); estruturação e formatação dos arquivos Markdown `stack.md`, `padroes.md` e `responsabilidades.md` com base no PDF e na issue #18.
- **Como foi orientada:** Forneci o contexto do projeto e orientei a IA a manter o tom técnico de sistemas distribuídos, garantir tabelas precisas e não inventar informações.
- **Avaliação:** Usei a IA como ferramenta de consulta e apoio. Validei os resultados com a subida do ambiente via `docker compose up`, importação do realm, obtenção de token via `curl` e conferência dos arquivos com o PDF e prints do GitHub. As decisões e commits foram feitos por mim.

### Luerson
- **Ferramentas:** Claude (Anthropic).
- **Onde atuou:** Montagem do Docker Compose e Dockerfiles (issue #52); revisão da expiração de reservas (issue #53); implementação de setores e operações do gestor (issues #55 e #39); redação do ADR-004 (issue #79); adaptação do kit de avaliação (issue #56); script de testes de resiliência (PR #85); revisão de PRs e organização de documentação.
- **Como foi orientada:** Usei a IA como ferramenta de consulta e apoio. As decisões, execução de comandos e commits foram feitos por mim. Revisei as sugestões.
- **Avaliação:** Validei os resultados por meio de CI, testes locais e execuções do kit de avaliação.
