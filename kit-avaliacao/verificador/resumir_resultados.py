#!/usr/bin/env python3
"""Gera docs/testes/resultados-kit.md a partir de kit-avaliacao/resultados/<grupo>/*.verificacao.json.
Uso (na raiz do repositório): python3 kit-avaliacao/verificador/resumir_resultados.py [perfil]"""
import json
import shutil
import sys
from datetime import date
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent.parent
ORIGEM = RAIZ / "kit-avaliacao" / "resultados" / "grupo_01"
DESTINO = RAIZ / "docs" / "testes"
CENARIOS = [("carga", "Carga contínua em 3 eventos"), ("pico", "Pico de acessos"),
            ("corrida", "500 clientes disputando 50 assentos"), ("idempotencia", "Requisições repetidas"),
            ("expiracao", "Reservas sem pagamento"), ("compensacao", "Pagamentos recusados")]
perfil = sys.argv[1] if len(sys.argv) > 1 else "leve"


def num(v, casas=1):
    """Número com vírgula decimal (padrão brasileiro)."""
    return f"{v:.{casas}f}".replace(".", ",")


linhas_resumo, detalhes = [], []
copiados = DESTINO / "kit"
copiados.mkdir(parents=True, exist_ok=True)
for nome, descricao in CENARIOS:
    arq = ORIGEM / f"{nome}.verificacao.json"
    if not arq.exists():
        linhas_resumo.append(f"| {nome} | {descricao} | não executado | | | | |")
        continue
    d = json.loads(arq.read_text(encoding="utf-8"))
    for extra in (f"{nome}.verificacao.json", f"{nome}.resumo.json"):
        if (ORIGEM / extra).exists():
            shutil.copy2(ORIGEM / extra, copiados / extra)
    p = d["desempenho"]
    total = len(d["invariantes"])
    ok = total - d["violacoes"]
    linhas_resumo.append(
        f"| {nome} | {descricao} | {ok}/{total} {'✅' if d['violacoes'] == 0 else '❌'} | {num(p['requisicoes_por_s'])} | "
        f"{num(p['reservar_p95_ms'])} | {num(p['pagar_p95_ms'])} | {num(p['fluxo_p95_ms'] / 1000)} |")
    detalhes.append(f"\n### {nome}\n\n{descricao}. Duração: {num(p['duracao_s'])} s; reservas aceitas: {p['reservas_ok']}; "
                    f"conflitos (409): {p['conflitos']}; pagamentos aprovados: {p['pagamentos_aprovados']}; "
                    f"recusados: {p['pagamentos_recusados']}; assentos vendidos: {p['assentos_vendidos']}; "
                    f"vendas confirmadas ao cliente conferidas: {p['vendas_confirmadas_cliente']}; "
                    f"taxa de erro: {num(p['taxa_erro'] * 100, 2)}%.\n\n| Invariante | Resultado | Valor |\n| :--- | :---: | ---: |")
    for c in d["invariantes"]:
        detalhes.append(f"| {c['invariante']} | {'OK' if c['ok'] else 'FALHA'} | {c['valor']} |")
if (ORIGEM.parent / "comparativo.csv").exists():
    shutil.copy2(ORIGEM.parent / "comparativo.csv", copiados / "comparativo.csv")

texto = f"""# Resultados do kit de avaliação

Execução de {date.today().strftime('%d/%m/%Y')}, perfil `{perfil}`, com o kit compartilhado do professor adaptado ao TicketFlow (`kit-avaliacao/`, alterações em `kit-avaliacao/ALTERACOES.md` e decisões no ADR-006). Ambiente: Docker Compose local, com prazo de pagamento de 20 s, expiração a cada 2 s e relay do Outbox a cada 1 s.

Como reproduzir:

```bash
RESERVA_PRAZO_PAGAMENTO=20s RESERVA_EXPIRACAO_INTERVALO=PT2S OUTBOX_RELAY_INTERVALO_MS=1000 docker compose up -d --build
cd kit-avaliacao && ./executar.sh adaptadores/grupo_01.json {perfil}
```

## Resumo

| Cenário | O que testa | Invariantes | Requisições/s | Reservar p95 (ms) | Pagar p95 (ms) | Fluxo completo p95 (s) |
| :--- | :--- | :---: | ---: | ---: | ---: | ---: |
""" + "\n".join(linhas_resumo) + """

**Leitura dos tempos.** Reservar e pagar respondem em poucos milissegundos, porque a reserva é decidida pela trava no Redis e o pagamento é processado de forma assíncrona (resposta 202). O fluxo completo inclui a espera do cliente até a SAGA terminar: comando ao Serviço de Eventos e Assentos pelo Outbox e pelo RabbitMQ, cobrança e venda dos assentos. Esse tempo maior é o custo da consistência eventual escolhida no ADR-002.

**Consistência eventual observada.** A reserva aparece como confirmada quando o pagamento é aprovado (estado `CONFIRMANDO`), e o assento passa a vendido cerca de 1 s depois. Por isso o `executar.sh` espera alguns segundos antes de verificar (ver `kit-avaliacao/ALTERACOES.md`).

Os arquivos de cada execução estão em `docs/testes/kit/` (`*.verificacao.json`, `*.resumo.json` do k6 e `comparativo.csv`).

## Detalhes por cenário
""" + "\n".join(detalhes) + "\n"
(DESTINO / "resultados-kit.md").write_text(texto, encoding="utf-8")
print(f"gerado {DESTINO / 'resultados-kit.md'} e copiados os arquivos para {copiados}")
