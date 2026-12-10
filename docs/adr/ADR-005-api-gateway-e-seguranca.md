# ADR-005: API Gateway e segurança

- **Status:** Pendente
- **Data:** 2026-12-09
- **Issue:** #66

## Contexto

O TicketFlow é formado por serviços independentes (Eventos e Assentos, Reservas e Pagamentos), cada um com sua porta. Sem um ponto de entrada comum, o cliente precisaria conhecer o endereço de cada serviço, e autenticação, autorização e limite de requisições teriam de ser repetidos em todos eles. A proposta do projeto escolheu o padrão **API Gateway**, com o Spring Cloud Gateway, o **Keycloak** como provedor de identidade (OAuth 2.0 e JWT) e o **Redis** para o *rate limiting*.

O ADR-006 manteve a autenticação no perfil normal e definiu que os serviços identificam o usuário pelos cabeçalhos `X-Usuario-Id` e `X-Usuario-Perfil`, enquanto o gateway não existisse. Os identificadores de usuário são inteiros, e os serviços já conferem o dono de cada reserva e ingresso a partir desses cabeçalhos.

Ficaram em aberto as decisões abaixo, listadas no índice dos ADRs:

1. Onde o token JWT emitido pelo Keycloak é validado: só no gateway ou também em cada serviço.
2. Quais papéis existem e o que cada um pode fazer.
3. Como o usuário do token chega aos serviços.
4. Algoritmo e chave do *rate limiting*: por usuário ou por IP.
5. Se o *rate limiting* usa a mesma instância de Redis das travas de assento.
6. Como o perfil de teste do kit de avaliação (ADR-006) passa pelo gateway.

Os critérios que orientam a decisão são os da proposta e da disciplina: **nenhum usuário consegue agir em nome de outro**, o pico de abertura de vendas não pode derrubar o sistema, latência p95 da reserva abaixo de 300 ms e simplicidade, para uma equipe de seis pessoas em um semestre.

## Decisão

O `api-gateway` (Spring Cloud Gateway, porta 8080) é o **ponto de entrada único** dos clientes. Ele encaminha `/eventos/**` para o Serviço de Eventos e Assentos e `/reservas/**` e `/ingressos/**` para o Serviço de Reservas. O Serviço de Pagamentos **não é exposto**: só o Serviço de Reservas o chama, dentro da SAGA (ADR-002). Qualquer outra rota é recusada (403). Só `/actuator/health` é liberado sem token, para o *healthcheck* do Docker Compose.

1. **O JWT é validado só no gateway.** O gateway atua como *resource server* OAuth 2.0: confere a assinatura do token com as chaves públicas do realm `ticketflow` (endpoint JWKS do Keycloak, buscadas uma vez e guardadas em cache), o emissor (`iss`) e a validade. Não há consulta ao Keycloak a cada requisição. Sem token, ou com token inválido, vencido ou de outro emissor, a resposta é **401**. Os serviços internos não validam o token.

   O token é obtido no Keycloak pelo cliente `ticketflow-api` (cliente confidencial do realm `ticketflow`). Em desenvolvimento e nos testes manuais, usa-se o fluxo de senha (`grant_type=password`), com dois usuários de teste, um de cada papel, importados com o realm pelo Docker Compose. Um *front-end* real usaria o fluxo *authorization code* com PKCE; o gateway não muda, porque só valida o token, qualquer que seja o fluxo que o emitiu.
2. **Dois papéis no realm, com autorização em duas camadas.** Os papéis são `USUARIO` e `GESTOR_EVENTO`, lidos da claim `realm_access.roles`.
   - O **gateway** faz a autorização por rota: consultar eventos e assentos (`GET /eventos/**`), reservar e ver ingressos (`/reservas/**` e `/ingressos/**`) exigem qualquer um dos dois papéis; criar, alterar e excluir eventos e assentos exige `GESTOR_EVENTO`. Um token válido sem o papel exigido recebe **403**.
   - Os **serviços** fazem a autorização por recurso: um usuário só vê e altera as próprias reservas e ingressos; o gestor vê todos. O gateway não conhece os donos dos recursos.
3. **O usuário chega aos serviços em cabeçalhos preenchidos pelo gateway.** O id do usuário vem da claim `id_usuario`, um atributo inteiro do usuário no Keycloak colocado no token por um *mapper* do realm. O gateway grava esse id em `X-Usuario-Id` e o papel em `X-Usuario-Perfil` (`GESTOR_EVENTO` se o usuário tiver esse papel, `USUARIO` nos outros casos). **Os cabeçalhos `X-Usuario-*` enviados pelo cliente são sempre descartados**, para que ninguém se passe por outro usuário. Um token sem `id_usuario` inteiro e positivo é recusado com 401. Assim, os serviços continuam lendo os mesmos cabeçalhos do ADR-006, sem mudança de código.
4. **Rate limiting por usuário, com *token bucket* no Redis.** O gateway aplica o filtro `RequestRateLimiter` em todas as rotas. Cada usuário tem um balde que se recompõe a `GATEWAY_RATE_LIMIT_POR_SEGUNDO` requisições por segundo (20 por padrão) e acumula até `GATEWAY_RATE_LIMIT_RAJADA` (40 por padrão). Acima disso, a resposta é **429**, só para aquele usuário. A chave é o id do usuário do token. Sem token (perfil de teste), a chave é o `X-Usuario-Id` enviado pelo cliente e, na falta dele, o IP de origem.
5. **A mesma instância de Redis das travas de assento.** O *rate limiting* usa o Redis que o Serviço de Reservas já usa para as travas (ADR-003). As chaves dos dois usos têm prefixos diferentes (`assento:trava:*` e `request_rate_limiter.*`) e não se misturam.
6. **Perfil de teste com a autenticação desligada.** Com `GATEWAY_AUTENTICACAO_HABILITADA=false`, o gateway não exige token e repassa os cabeçalhos `X-Usuario-*` enviados pelo kit, como previsto no ADR-006. O roteamento e o *rate limiting* continuam ativos. Em qualquer outro ambiente, a autenticação fica ligada; esse é o valor padrão.

## Alternativas consideradas

**Validar o JWT também em cada serviço (defesa em profundidade, *Zero Trust*).** Adiada. Cada serviço deixaria de confiar no gateway e conferiria o token por conta própria, o que protege contra quem alcançar um serviço diretamente pela rede interna. O custo é configurar o *resource server* e o Keycloak em três serviços e repassar o token em cada chamada entre serviços, inclusive na SAGA. No escopo do projeto, os serviços só são alcançáveis pela rede interna do Compose, e o gateway é o único exposto aos clientes. Fica como a principal melhoria de segurança futura.

**Introspecção do token no Keycloak a cada requisição.** Descartada. Permitiria revogar um token na hora, mas acrescentaria uma chamada de rede ao Keycloak em toda requisição e faria dele uma dependência síncrona de todo o sistema. Isso pesa contra a meta de p95 abaixo de 300 ms e contra a disponibilidade no pico de vendas. A validação local pela assinatura não depende do Keycloak depois que as chaves estão em cache. Para limitar a janela de um token roubado, os tokens de acesso têm vida curta (5 minutos, o padrão do Keycloak, mantido no realm).

**Usar o `sub` do Keycloak (UUID) como id do usuário.** Descartada. Os serviços e bancos usam ids inteiros (ADR-006), e trocar o tipo exigiria migrar todos eles. O atributo `id_usuario` com um *mapper* liga o usuário do Keycloak ao id já usado no sistema.

**Rate limiting por IP.** Descartada como chave principal. Usuários atrás da mesma rede (uma universidade, uma operadora móvel) compartilham o IP e seriam bloqueados juntos, enquanto um único usuário com vários IPs escaparia do limite. O limite por usuário é mais justo no pico de abertura de vendas. O IP fica só como última opção, quando não há usuário identificado.

**Janela fixa (contador por segundo) em vez de *token bucket*.** Descartada. A janela fixa permite o dobro do limite na virada de uma janela para a outra e não aceita rajadas curtas. O *token bucket* absorve a rajada natural de um usuário que abre a página do evento e reserva logo em seguida, mantendo a taxa média limitada. É o algoritmo já oferecido pelo Spring Cloud Gateway com o Redis.

**Uma instância de Redis só para o rate limiting.** Adiada. Isolaria as duas funções, de modo que uma falha ou sobrecarga em uma não afetasse a outra (*Bulkhead*). Para a carga do projeto, uma instância atende com folga, e o ambiente fica com um componente a menos.

**Outro gateway (NGINX, Kong).** Descartada. Exigiria outra linguagem de configuração e plugins para JWT e *rate limiting*. O Spring Cloud Gateway segue a stack Java/Spring de todos os serviços e foi a escolha da proposta.

## Consequências

- Os clientes passam a conhecer um único endereço, e autenticação, autorização por rota e *rate limiting* ficam num só lugar. O Serviço de Pagamentos deixa de ser acessível pelos clientes.
- **Os serviços confiam nos cabeçalhos `X-Usuario-*`.** Quem alcançar um serviço diretamente, sem passar pelo gateway, pode se passar por qualquer usuário. Por isso, só o gateway deve ser exposto fora da rede interna. No Docker Compose, as portas dos serviços continuam abertas no computador, apenas para desenvolvimento. Hoje, sem os cabeçalhos, o Serviço de Reservas assume o usuário 1; com o gateway na frente, isso não acontece, mas o padrão deve passar a ser recusar a requisição.
- A decisão é verificada pelos testes do gateway: 401 sem token, com token de outra chave, de outro emissor ou sem `id_usuario`; 403 para escrita em eventos por `USUARIO`, para token sem papel e para rota não exposta; troca dos cabeçalhos `X-Usuario-*` enviados pelo cliente pelos do token; 429 só para o usuário que passou do limite; e repasse dos cabeçalhos do kit com a autenticação desligada.
- O gateway é um ponto único de entrada: se ele cair, nenhum cliente acessa o sistema. Como não guarda estado (o estado do *rate limiting* fica no Redis), é possível rodar mais de uma instância atrás de um balanceador quando for necessário.
- Um token continua válido até expirar, mesmo que o usuário seja desativado no Keycloak. É o preço de não consultar o Keycloak a cada requisição.
- O emissor configurado no gateway precisa ser igual ao do token. No Compose, os clientes pedem o token em `localhost:8180`, e o gateway busca as chaves pelo endereço interno do Keycloak.
- O Redis passa a atender as travas de assento e o *rate limiting*. Uma falha nele afeta as duas funções: as reservas param (ADR-003), e o filtro de *rate limiting* deixa de limitar as requisições.
- O perfil de teste não exercita a autenticação. Os testes de 401, 403 e 429 rodam no perfil normal, nos testes do gateway (Testcontainers com Redis real e tokens assinados no próprio teste), como já assumido no ADR-006.
- Os resultados do kit de 09/12 foram medidos com o kit chamando os serviços diretamente, sem o gateway. Ao apontar o kit para o gateway, o *rate limiting* continua ativo por `X-Usuario-Id`, e os limites precisam comportar a taxa por usuário dos cenários de carga e pico, ou ser elevados por variável de ambiente no perfil de teste.
