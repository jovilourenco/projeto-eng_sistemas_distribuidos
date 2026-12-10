# Alterações em relação ao kit original

A cópia do kit entrou sem alterações no commit `f5fbdd2`. Tudo o que mudou está nos commits seguintes desta pasta; `git diff f5fbdd2 HEAD -- kit-avaliacao` mostra a diferença completa. As decisões estão no ADR-006.

## O que não mudou (exigência do professor)

- A massa de dados (`dados/`).
- Os cenários e perfis (`testes/cenarios.js`).
- As invariantes conferidas (`verificador/`).

## O que mudou e por quê

| Arquivo | Mudança | Motivo |
| :--- | :--- | :--- |
| `adaptadores/grupo_01.json` | Rotas, campos e status do TicketFlow | O nosso contrato usa outros nomes (`/ingressos`, `PAGO`, `CANCELADO`) |
| `carga/` (novo) | Reset e carga dos dados por SQL e Redis, e geração do mapa de ids | As rotas `/_teste` não existem no código de produção |
| `testes/ids.js` (novo) e `testes/lib.js` | Tradução entre os códigos do kit (`E1`, `ARENA-A-01-001`, `U000123`) e os ids inteiros do sistema | O TicketFlow usa ids inteiros |
| `executar.sh` | Chama `carga/` no lugar das rotas `/_teste` e informa o caminho do mapa de ids ao k6 | Consequência das duas linhas acima |
| `verificador/verificar.py` (`ler_log`) | Aceita também o formato `INFO[...] VENDA ...` do console do k6 2.x, além de `msg="VENDA ..."` | Com o k6 2.4, nenhuma linha casava com o padrão original, e a invariante "nenhuma venda confirmada ao cliente se perdeu" passava sem conferir nada |
| `executar.sh` (espera antes de verificar) | Espera `ESPERA_VERIFICACAO` segundos (padrão 10) entre o fim do k6 e o verificador | Consistência eventual da SAGA (ADR-002): a reserva é mostrada como confirmada quando o pagamento é aprovado, e o assento passa a vendido cerca de 1 s depois. No pico, 2 compras criadas no último segundo ainda não tinham concluído a venda quando o verificador rodou; segundos depois, todas estavam concluídas |
| `verificador/estado_bancos.py` (novo) e `verificador/verificar.py` | O estado final (vendas, pagamentos aprovados e reservas) é lido dos bancos de cada serviço, no mesmo formato de `GET /_teste/vendas`, com ids traduzidos de volta para os códigos do kit e valores convertidos de reais para centavos. Em `verificar.py`, só a função `buscar_vendas` mudou: com `"estado_final": {"fonte": "bancos"}` no adaptador, ela chama o novo módulo; as invariantes não mudaram | As rotas `/_teste` não existem no código de produção |

## A fazer

- Fechar o adaptador quando a compra com vários assentos e o pagamento estiverem prontos.

## Ajustes ao contrato do TicketFlow (adaptador e `testes/lib.js`)

- **Rotas por endereço:** `rota.base_url` opcional; sem o API Gateway, a listagem de assentos vai ao Serviço de Eventos e Assentos e o restante ao Serviço de Reservas.
- **Usuário:** o TicketFlow usa autenticação simulada por cabeçalhos (`X-Usuario-Id`, `X-Usuario-Perfil`). A reserva e o pagamento enviam o dono da compra; o acompanhamento do status usa o perfil de gestor.
- **`simulacao` em maiúsculas:** o enum do serviço aceita `APROVAR`, `RECUSAR` e `ATRASAR`; o kit envia em minúsculas.
- **Pagamento:** `402` (recusado) e `409` (reserva expirada ou cancelada) contam como recusa, e `202` aguarda o status final.
