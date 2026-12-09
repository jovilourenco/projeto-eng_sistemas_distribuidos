"""Estado final do TicketFlow lido direto dos bancos, no formato de GET /_teste/vendas (CONTRATO.md, 2.3).

O TicketFlow não tem as rotas /_teste em produção (ADR-006). Este módulo monta a mesma resposta a partir dos
bancos de cada serviço, traduzindo os ids inteiros de volta para os códigos do kit com o mapa gerado por
carga/gerar_sql.py. As invariantes conferidas em verificar.py não mudam.

Fontes:
- vendas: assentos VENDIDO no evento_assento_db; o dono da venda é a compra em id_compra (ADR-003).
- reservas: reserva.reserva e reserva.ingresso no reserva_db; o status segue StatusReserva.de do serviço.
- pagamentos_aprovados: pagamento.pagamento com status APROVADO no pagamento_db; valor em centavos.
"""
import json
import os
import subprocess
from decimal import Decimal
from pathlib import Path

RAIZ_KIT = Path(__file__).resolve().parent.parent
RAIZ_REPO = RAIZ_KIT.parent

# StatusReserva (serviço) -> status do contrato do kit
STATUS_KIT = {"RESERVADA": "reservada", "PAGAMENTO_EM_PROCESSAMENTO": "pendente", "CONFIRMADA": "confirmada",
              "RECUSADA": "recusada", "EXPIRADA": "expirada", "CANCELADA": "cancelada"}


def status_reserva(estado, motivo, pagamento_solicitado):
    """Mesma regra de StatusReserva.de no reserva-service."""
    if estado in ("INICIADA", "AGUARDANDO_PAGAMENTO"):
        status = "PAGAMENTO_EM_PROCESSAMENTO" if pagamento_solicitado else "RESERVADA"
    elif estado == "PROCESSANDO_PAGAMENTO":
        status = "PAGAMENTO_EM_PROCESSAMENTO"
    elif estado in ("CONFIRMANDO", "CONCLUIDA"):
        status = "CONFIRMADA"
    else:  # COMPENSANDO, CANCELADA
        status = {"PAGAMENTO_RECUSADO": "RECUSADA", "PRAZO_VENCIDO": "EXPIRADA"}.get(motivo, "CANCELADA")
    return STATUS_KIT[status]


def centavos(valor):
    """Valor em reais vindo do banco (numeric) -> inteiro em centavos, sem erro de ponto flutuante."""
    return int((Decimal(str(valor)) * 100).to_integral_value())


def codigo_assento(setores, id_assento):
    """Mesma regra de codigoAssento em testes/ids.js."""
    for s in setores:
        if s["base"] <= id_assento < s["base"] + s["filas"] * s["por_fila"]:
            desloc = id_assento - s["base"]
            return f"{s['prefixo']}-{desloc // s['por_fila'] + 1:02d}-{desloc % s['por_fila'] + 1:03d}"
    return f"desconhecido-{id_assento}"


def codigo_usuario(id_usuario):
    return f"U{id_usuario:06d}"


def _variaveis_env():
    """Lê o .env da raiz do repositório (mesmo arquivo que carga/carregar.sh usa); o ambiente tem prioridade."""
    valores = {}
    arquivo = RAIZ_REPO / ".env"
    if arquivo.exists():
        for linha in arquivo.read_text(encoding="utf-8").splitlines():
            linha = linha.strip()
            if linha and not linha.startswith("#") and "=" in linha:
                chave, valor = linha.split("=", 1)
                valores[chave.strip()] = valor.strip().strip('"').strip("'")
    valores.update({k: v for k, v in os.environ.items() if k in ("DB_USER",)})
    return valores


def _consultar(container, usuario, banco, sql):
    """Executa uma consulta que devolve um único valor JSON, via psql dentro do contêiner do Postgres."""
    r = subprocess.run(["docker", "exec", "-i", container, "psql", "-X", "-q", "-At", "-v", "ON_ERROR_STOP=1",
                        "-U", usuario, "-d", banco], input=sql, capture_output=True, text=True, timeout=120)
    if r.returncode != 0:
        raise RuntimeError(f"consulta ao banco {banco} falhou: {r.stderr.strip()}")
    saida = r.stdout.strip()
    return json.loads(saida) if saida else []


SQL_VENDAS = """
SELECT coalesce(json_agg(json_build_object('assento', id_assento, 'compra', id_compra) ORDER BY id_assento), '[]')
FROM evento_assento.assento
WHERE id_evento = {id_evento} AND status = 'VENDIDO';
"""

SQL_RESERVAS = """
SELECT coalesce(json_agg(json_build_object(
         'id', r.id_reserva, 'usuario', r.id_usuario, 'estado', r.estado, 'motivo', r.motivo_cancelamento,
         'pagamento_solicitado', r.chave_pagamento IS NOT NULL, 'chave', r.chave_idempotencia,
         'assentos', (SELECT coalesce(json_agg(i.id_assento ORDER BY i.id_assento), '[]')
                      FROM reserva.ingresso i WHERE i.id_reserva = r.id_reserva))), '[]')
FROM reserva.reserva r
WHERE r.id_evento = {id_evento};
"""

SQL_PAGAMENTOS = """
SELECT coalesce(json_agg(json_build_object('compra', id_compra, 'valor', valor, 'chave', chave_idempotencia)), '[]')
FROM pagamento.pagamento
WHERE status = 'APROVADO';
"""


def buscar(adaptador, evento_id):
    """Devolve o estado final do evento no formato de GET /_teste/vendas."""
    cfg = adaptador.get("estado_final") or {}
    container = cfg.get("container_postgres", "ticketflow_postgres")
    mapa_arquivo = Path(os.environ.get("MAPA_IDS") or RAIZ_KIT / "carga" / "saida" / "mapa_ids.json")
    mapa = json.loads(mapa_arquivo.read_text(encoding="utf-8"))
    evento = mapa["eventos"][evento_id]
    usuario = _variaveis_env().get("DB_USER")
    if not usuario:
        raise RuntimeError("DB_USER não encontrado no .env da raiz do repositório")

    vendas_banco = _consultar(container, usuario, "evento_assento_db", SQL_VENDAS.format(id_evento=evento["id"]))
    reservas_banco = _consultar(container, usuario, "reserva_db", SQL_RESERVAS.format(id_evento=evento["id"]))
    pagamentos_banco = _consultar(container, usuario, "pagamento_db", SQL_PAGAMENTOS)

    reservas_por_id = {str(r["id"]): r for r in reservas_banco}
    vendas = []
    for v in vendas_banco:
        compra = str(v["compra"]) if v["compra"] else None
        r = reservas_por_id.get(compra, {})
        vendas.append({"reserva_id": compra, "assento_id": codigo_assento(evento["setores"], v["assento"]),
                       "usuario_id": codigo_usuario(r["usuario"]) if r else None,
                       "idempotency_key": r.get("chave")})
    # Pagamentos não guardam o evento: ficam só os das compras deste evento.
    pagamentos = [{"reserva_id": str(p["compra"]), "valor": centavos(p["valor"]), "idempotency_key": p["chave"]}
                  for p in pagamentos_banco if str(p["compra"]) in reservas_por_id]
    reservas = [{"reserva_id": str(r["id"]),
                 "status": status_reserva(r["estado"], r["motivo"], r["pagamento_solicitado"]),
                 "assento_ids": [codigo_assento(evento["setores"], a) for a in r["assentos"]],
                 "idempotency_key": r["chave"]} for r in reservas_banco]
    return {"evento_id": evento_id, "vendas": vendas, "pagamentos_aprovados": pagamentos, "reservas": reservas}
