#!/usr/bin/env python3
"""
Testes de resiliência do TicketFlow (plano de testes, seção "Resiliência").

Executa dois cenários com o docker compose da raiz do repositório no ar:

  1. Broker fora do ar (RabbitMQ): compras feitas com o broker parado ficam
     registradas no Transactional Outbox e são concluídas quando ele volta,
     sem perder comando nem cobrar duas vezes (ADR-001, ADR-004).

  2. Pagamentos fora do ar: o pedido de pagamento responde rápido com erro
     controlado (202, pagamento em processamento), o Circuit Breaker abre,
     o assento continua reservado e, quando o serviço volta, a SAGA resolve
     a tentativa incerta (ANULADA) e a compra pode ser paga de novo (ADR-002).

Uso (na raiz do repositório, com os serviços no ar):
    docker compose up -d --build
    python3 scripts/teste_resiliencia.py

O relatório é gravado em docs/testes/resultados-resiliencia.md.
Só usa a biblioteca padrão do Python.
"""
import datetime as dt
import json
import os
import statistics
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

EVENTOS = os.environ.get("EVENTOS_URL", "http://localhost:8081")
RESERVAS = os.environ.get("RESERVAS_URL", "http://localhost:8083")
CONTAINER_POSTGRES = "ticketflow_postgres"
RELATORIO = os.path.join("docs", "testes", "resultados-resiliencia.md")

N_BROKER = int(os.environ.get("N_BROKER", "10"))
N_PAGAMENTO = int(os.environ.get("N_PAGAMENTO", "8"))
USUARIO = 9001

linhas = []          # relatório em Markdown
falhas = []          # critérios não atendidos


# ----------------------------------------------------------------- utilitários

def agora_utc():
    return dt.datetime.now(dt.timezone.utc)


def log(texto=""):
    print(texto, flush=True)
    linhas.append(texto)


def criterio(ok, descricao):
    marca = "OK" if ok else "FALHOU"
    log(f"- **{marca}**: {descricao}")
    if not ok:
        falhas.append(descricao)


def http(metodo, url, corpo=None, cabecalhos=None, timeout=15):
    dados = json.dumps(corpo).encode() if corpo is not None else None
    req = urllib.request.Request(url, data=dados, method=metodo)
    req.add_header("Content-Type", "application/json")
    for k, v in (cabecalhos or {}).items():
        req.add_header(k, str(v))
    inicio = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            codigo, texto = resp.status, resp.read().decode()
    except urllib.error.HTTPError as e:
        codigo, texto = e.code, e.read().decode()
    duracao = time.perf_counter() - inicio
    try:
        corpo_resp = json.loads(texto) if texto else None
    except json.JSONDecodeError:
        corpo_resp = texto
    return codigo, corpo_resp, duracao


def sql(banco, consulta):
    """Executa SQL no Postgres do compose e devolve as linhas (colunas separadas por |)."""
    cmd = ["docker", "exec", "-i", CONTAINER_POSTGRES, "sh", "-c",
           'psql -X -q -At -F "|" -U "$POSTGRES_USER" -d "$0"', banco]
    r = subprocess.run(cmd, input=consulta, capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(f"psql falhou em {banco}: {r.stderr.strip()}")
    return [l.split("|") for l in r.stdout.strip().splitlines() if l]


def compose(*args):
    subprocess.run(["docker", "compose", *args], check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def saude(container):
    r = subprocess.run(["docker", "inspect", "-f", "{{.State.Health.Status}}", container],
                       capture_output=True, text=True)
    return r.stdout.strip()


def esperar_saudavel(container, limite=180):
    fim = time.time() + limite
    while time.time() < fim:
        if saude(container) == "healthy":
            return True
        time.sleep(2)
    return False


def logs_reserva(desde):
    r = subprocess.run(["docker", "compose", "logs", "--no-color", "--since", desde, "reserva-service"],
                       capture_output=True, text=True)
    return r.stdout.splitlines()


def lista_sql(ids):
    return ",".join(f"'{i}'" for i in ids)


def resumo_tempos(tempos):
    ms = [t * 1000 for t in tempos]
    return (f"mín {min(ms):.0f} ms · média {statistics.mean(ms):.0f} ms · "
            f"máx {max(ms):.0f} ms")


# ----------------------------------------------------------------- API

def criar_evento(nome, quantidade):
    codigo, evento, _ = http("POST", f"{EVENTOS}/eventos", {
        "titulo": nome,
        "descricao": "Evento criado pelo teste de resiliência",
        "dataEvento": "2027-06-20T20:00:00",
        "tipoEvento": {"id": 4},
    })
    if codigo not in (200, 201):
        raise RuntimeError(f"Falha ao criar evento: HTTP {codigo} {evento}")
    id_evento = evento["id"]
    codigo, _, _ = http("POST", f"{EVENTOS}/eventos/{id_evento}/assentos",
                        {"quantidade": quantidade, "tipoAssento": "PISTA", "valor": 100.00})
    if codigo not in (200, 201):
        raise RuntimeError(f"Falha ao criar assentos: HTTP {codigo}")
    _, assentos, _ = http("GET", f"{EVENTOS}/eventos/{id_evento}/assentos")
    return id_evento, sorted(a["id"] for a in assentos)


def reservar(id_evento, id_assento):
    codigo, corpo, duracao = http("POST", f"{RESERVAS}/reservas",
                                  {"idEvento": id_evento, "idAssentos": [id_assento]},
                                  {"X-Usuario-Id": USUARIO, "Idempotency-Key": str(uuid.uuid4())})
    if codigo not in (200, 201, 202):
        raise RuntimeError(f"Falha ao reservar assento {id_assento}: HTTP {codigo} {corpo}")
    return corpo["id"], codigo, duracao


def pagar(id_reserva, simulacao="APROVAR"):
    return http("POST", f"{RESERVAS}/reservas/{id_reserva}/pagamento",
                {"metodo": "PIX", "simulacao": simulacao},
                {"X-Usuario-Id": USUARIO, "Idempotency-Key": str(uuid.uuid4())})


def consultar(id_reserva):
    _, corpo, _ = http("GET", f"{RESERVAS}/reservas/{id_reserva}", cabecalhos={"X-Usuario-Id": USUARIO})
    return corpo


def esperar(ids, condicao, limite):
    """Consulta as reservas até todas atenderem a condição; devolve (ok, segundos, estados)."""
    inicio = time.time()
    while True:
        estados = {i: consultar(i) for i in ids}
        if all(condicao(r) for r in estados.values()):
            return True, time.time() - inicio, estados
        if time.time() - inicio > limite:
            return False, time.time() - inicio, estados
        time.sleep(2)


def contar(valores):
    saida = {}
    for v in valores:
        saida[v] = saida.get(v, 0) + 1
    return ", ".join(f"{k}: {n}" for k, n in sorted(saida.items())) or "nenhum"


def assentos_por_status(id_evento):
    linhas_sql = sql("evento_assento_db",
                     f"SELECT status, count(*) FROM evento_assento.assento "
                     f"WHERE id_evento = {id_evento} GROUP BY status ORDER BY status;")
    return {s: int(n) for s, n in linhas_sql}


def outbox_pendente(ids):
    return int(sql("reserva_db",
                   f"SELECT count(*) FROM reserva.outbox_event WHERE processado = false "
                   f"AND agregado_id IN ({lista_sql(ids)});")[0][0])


def pagamentos(ids):
    return sql("pagamento_db",
               f"SELECT id_compra, status FROM pagamento.pagamento "
               f"WHERE id_compra IN ({lista_sql(ids)}) ORDER BY id_compra;")


# ----------------------------------------------------------------- cenário 1

def cenario_broker():
    log("## Cenário 1 — RabbitMQ fora do ar durante as compras")
    log()
    log(f"Objetivo: nenhum comando perdido ao derrubar o broker durante a publicação (ADR-004). "
        f"{N_BROKER} compras, cada uma com 1 assento, reserva e pagamento (APROVAR) "
        f"enviados com o broker parado.")
    log()
    id_evento, assentos = criar_evento("Resiliência — broker", N_BROKER)
    log(f"Evento {id_evento} criado com {len(assentos)} assentos.")

    compose("stop", "rabbitmq")
    log(f"`docker compose stop rabbitmq` às {agora_utc():%H:%M:%S} UTC.")
    ids, tempos, codigos = [], [], []
    for a in assentos:
        id_reserva, codigo, duracao = reservar(id_evento, a)
        ids.append(id_reserva)
        tempos.append(duracao)
        codigos.append(codigo)
        c, _, d = pagar(id_reserva)
        tempos.append(d)
        codigos.append(c)
    log(f"Requisições com o broker parado: códigos HTTP {contar(codigos)}; {resumo_tempos(tempos)}.")

    time.sleep(12)  # mais de dois ciclos do relay do Outbox (5 s)
    pend = outbox_pendente(ids)
    estados = [consultar(i)["estado"] for i in ids]
    st = assentos_por_status(id_evento)
    n_pag = len(pagamentos(ids))
    log()
    log("Situação 12 s depois, ainda com o broker parado:")
    log(f"- Outbox do Serviço de Reservas: {pend} comando(s) pendente(s) (processado = false)")
    log(f"- Estado das reservas: {contar(estados)}")
    log(f"- Assentos do evento: {st}")
    log(f"- Cobranças no Serviço de Pagamentos: {n_pag}")
    log()
    criterio(all(c in (200, 201, 202) for c in codigos),
             "a API continua aceitando reservas e pedidos de pagamento sem o broker (nenhum 5xx)")
    criterio(pend >= N_BROKER, "os comandos ficam guardados no Outbox enquanto o broker está fora")
    criterio(n_pag == 0, "nenhuma cobrança antes de os assentos serem reservados")

    compose("start", "rabbitmq")
    volta = agora_utc()
    esperar_saudavel("ticketflow_rabbitmq")
    log()
    log(f"`docker compose start rabbitmq` às {volta:%H:%M:%S} UTC.")
    ok, segundos, finais = esperar(ids, lambda r: r["estado"] in ("CONCLUIDA", "CANCELADA"), 240)
    total = (agora_utc() - volta).total_seconds()
    log(f"Todas as compras chegaram a um estado final {total:.0f} s depois de o broker voltar.")
    log()
    # CONCLUIDA grava o evento compra.concluida no Outbox na mesma transação; o relay o publica no ciclo
    # seguinte (até 5 s). Espera o Outbox esvaziar em vez de conferir no mesmo instante.
    limite = time.time() + 30
    pend = outbox_pendente(ids)
    while pend > 0 and time.time() < limite:
        time.sleep(1)
        pend = outbox_pendente(ids)
    st = assentos_por_status(id_evento)
    pags = pagamentos(ids)
    aprovados = [p for p in pags if p[1] == "APROVADO"]
    log("Situação final:")
    log(f"- Estado das reservas: {contar(r['estado'] for r in finais.values())}")
    log(f"- Outbox pendente: {pend}")
    log(f"- Assentos do evento: {st}")
    log(f"- Cobranças: {contar(p[1] for p in pags)}")
    log()
    criterio(ok and all(r["estado"] == "CONCLUIDA" for r in finais.values()),
             f"as {N_BROKER} compras foram concluídas depois que o broker voltou")
    criterio(pend == 0, "o Outbox foi esvaziado (nenhum comando perdido)")
    criterio(st.get("VENDIDO", 0) == N_BROKER, f"os {N_BROKER} assentos estão VENDIDO")
    criterio(len(aprovados) == N_BROKER and len({p[0] for p in aprovados}) == N_BROKER,
             "exatamente uma cobrança aprovada por compra (sem cobrança duplicada)")
    log()


# ----------------------------------------------------------------- cenário 2

def cenario_pagamentos():
    log("## Cenário 2 — Serviço de Pagamentos fora do ar")
    log()
    log(f"Objetivo: erro controlado em menos de 1 s, Circuit Breaker aberto, assento preservado e "
        f"tentativa incerta resolvida pela SAGA quando o serviço volta (ADR-002). {N_PAGAMENTO} compras.")
    log()
    id_evento, assentos = criar_evento("Resiliência — pagamentos", N_PAGAMENTO)
    ids = [reservar(id_evento, a)[0] for a in assentos]
    ok, _, _ = esperar(ids, lambda r: r["estado"] == "AGUARDANDO_PAGAMENTO", 60)
    if not ok:
        raise RuntimeError("As reservas não chegaram a AGUARDANDO_PAGAMENTO; verifique o broker.")
    log(f"Evento {id_evento}: {N_PAGAMENTO} reservas em AGUARDANDO_PAGAMENTO (assentos RESERVADO).")

    compose("stop", "pagamento-service")
    marco = agora_utc()
    log(f"`docker compose stop pagamento-service` às {marco:%H:%M:%S} UTC.")
    log()
    log("| # | HTTP | tempo | status | estado |")
    log("|---|------|-------|--------|--------|")
    tempos, codigos = [], []
    for n, i in enumerate(ids, 1):
        codigo, corpo, duracao = pagar(i)
        tempos.append(duracao)
        codigos.append(codigo)
        log(f"| {n} | {codigo} | {duracao * 1000:.0f} ms | {corpo.get('status')} | {corpo.get('estado')} |")
    log()
    log(f"Tempo de resposta com Pagamentos fora: {resumo_tempos(tempos)}.")
    time.sleep(2)
    linhas_log = logs_reserva(marco.strftime("%Y-%m-%dT%H:%M:%SZ"))
    fallbacks = [l for l in linhas_log if "Fallback acionado" in l]
    abertos = [l for l in linhas_log if "is OPEN" in l]
    log(f"Logs do Serviço de Reservas: {len(fallbacks)} fallback(s), "
        f"{len(abertos)} chamada(s) barrada(s) pelo Circuit Breaker aberto.")
    if abertos:
        log()
        log("```")
        log(abertos[0].strip()[:300])
        log("```")
    st = assentos_por_status(id_evento)
    log(f"Assentos do evento com Pagamentos fora: {st}")
    log()
    criterio(all(c == 202 for c in codigos), "todas as tentativas receberam 202 (erro controlado, sem 5xx)")
    criterio(max(tempos) < 1.0, "cada resposta levou menos de 1 s")
    criterio(len(abertos) > 0, "o Circuit Breaker abriu e passou a barrar chamadas sem esperar o serviço")
    criterio(st.get("RESERVADO", 0) == N_PAGAMENTO, "os assentos continuam reservados para os compradores")

    compose("start", "pagamento-service")
    volta = agora_utc()
    esperar_saudavel("ticketflow_pagamento")
    log()
    log(f"`docker compose start pagamento-service` às {volta:%H:%M:%S} UTC. "
        f"Aguardando o SagaScheduler (ciclo de 30 s) resolver as tentativas incertas...")
    ok, _, finais = esperar(ids, lambda r: r["estado"] != "PROCESSANDO_PAGAMENTO", 180)
    total = (agora_utc() - volta).total_seconds()
    pags = pagamentos(ids)
    log(f"Tentativas resolvidas {total:.0f} s depois de o serviço voltar.")
    log(f"- Estado das reservas: {contar(r['estado'] for r in finais.values())}")
    log(f"- Registros no Serviço de Pagamentos: {contar(p[1] for p in pags)}")
    log()
    criterio(ok and all(r["estado"] == "AGUARDANDO_PAGAMENTO" for r in finais.values()),
             "a SAGA anulou as tentativas incertas e devolveu as compras para AGUARDANDO_PAGAMENTO")
    criterio(not any(p[1] == "APROVADO" for p in pags), "nenhuma cobrança feita enquanto o serviço estava fora")

    log()
    log("Novo pedido de pagamento (nova Idempotency-Key) com o serviço de volta:")
    codigos = [pagar(i)[0] for i in ids]
    ok, _, finais = esperar(ids, lambda r: r["estado"] in ("CONCLUIDA", "CANCELADA"), 120)
    pags = pagamentos(ids)
    aprovados = [p for p in pags if p[1] == "APROVADO"]
    st = assentos_por_status(id_evento)
    log(f"- Códigos HTTP: {contar(codigos)}")
    log(f"- Estado das reservas: {contar(r['estado'] for r in finais.values())}")
    log(f"- Registros no Serviço de Pagamentos: {contar(p[1] for p in pags)}")
    log(f"- Assentos do evento: {st}")
    log()
    criterio(ok and all(r["estado"] == "CONCLUIDA" for r in finais.values()),
             "as compras foram concluídas no novo pagamento")
    criterio(len(aprovados) == N_PAGAMENTO and len({p[0] for p in aprovados}) == N_PAGAMENTO,
             "exatamente uma cobrança aprovada por compra")
    criterio(st.get("VENDIDO", 0) == N_PAGAMENTO, f"os {N_PAGAMENTO} assentos estão VENDIDO")
    log()


# ----------------------------------------------------------------- main

def main():
    if not os.path.exists("docker-compose.yml"):
        sys.exit("Execute na raiz do repositório (onde está o docker-compose.yml).")
    for c in ("ticketflow_rabbitmq", "ticketflow_evento_assento", "ticketflow_pagamento", "ticketflow_reserva"):
        if saude(c) != "healthy":
            sys.exit(f"O container {c} não está saudável. Rode: docker compose up -d --build")

    inicio = agora_utc()
    log("# Resultados dos testes de resiliência")
    log()
    log(f"Gerado por `scripts/teste_resiliencia.py` em {inicio:%d/%m/%Y %H:%M} UTC, "
        f"com o `docker compose` da raiz do repositório (configuração padrão).")
    log()
    try:
        cenario_broker()
        cenario_pagamentos()
    finally:
        # Deixa o ambiente de pé mesmo se algo der errado no meio.
        compose("start", "rabbitmq", "pagamento-service")

    log("## Resumo")
    log()
    if falhas:
        log(f"{len(falhas)} critério(s) não atendido(s):")
        for f in falhas:
            log(f"- {f}")
    else:
        log("Todos os critérios foram atendidos.")
    os.makedirs(os.path.dirname(RELATORIO), exist_ok=True)
    with open(RELATORIO, "w", encoding="utf-8") as arq:
        arq.write("\n".join(linhas) + "\n")
    print(f"\nRelatório gravado em {RELATORIO}")
    sys.exit(1 if falhas else 0)


if __name__ == "__main__":
    main()
