#!/usr/bin/env python3
"""Benchmark pequeno, reprodutível e não destrutivo para empresa descartável (cria dados sintéticos)."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import math
import os
from pathlib import Path
from statistics import median
from time import perf_counter
from urllib.request import Request, urlopen
from urllib.parse import urlencode
import uuid

BASE = os.environ.get("STOCKFLOW_BENCH_URL", "http://localhost:18080/api/v1")


def request(path, token=None, method="GET", body=None, key=None, binary=False):
    headers = {"Authorization": "Bearer " + token} if token else {}
    if key:
        headers["Idempotency-Key"] = key
    data = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    started = perf_counter()
    with urlopen(Request(BASE + path, data=data, headers=headers, method=method), timeout=35) as response:
        payload = response.read()
    return (payload if binary else json.loads(payload) if payload else None), (perf_counter() - started) * 1000


def owner_token():
    return request("/auth/login", method="POST", body={
        "email": os.environ["STOCKFLOW_BOOTSTRAP_OWNER_EMAIL"],
        "password": os.environ["STOCKFLOW_BOOTSTRAP_OWNER_PASSWORD"],
        "companyId": os.environ["STOCKFLOW_BOOTSTRAP_COMPANY_ID"],
    })[0]["accessToken"]


def summary(samples):
    sorted_ms = sorted(samples)
    return {"requests": len(samples), "p50Ms": round(median(sorted_ms), 2),
            "p95Ms": round(sorted_ms[math.ceil(.95 * len(samples)) - 1], 2),
            "maxMs": round(max(sorted_ms), 2)}


def benchmark(output):
    token = owner_token()
    suffix = uuid.uuid4().hex[:10]
    location = request("/locations", token)[0]["items"][0]["id"]
    # Dados sintéticos: catálogo pequeno, 4 workers contendendo pelo mesmo produto.
    products = []
    for i in range(30):
        product = request("/products", token, "POST", {
            "name": "Benchmark " + suffix + " " + str(i), "stockManaged": True, "trackingMode": "NONE",
            "initialVariant": {"sku": f"BENCH-{suffix}-{i}", "baseUnit": "un", "fractionalAllowed": False},
        })[0]
        products.append(product)
    variant = products[0]["variants"][0]["id"]
    body = {"type": "IN", "variantId": variant, "locationId": location, "quantity": "1", "reason": "Benchmark"}
    keys = [str(uuid.uuid4()) for _ in range(40)]
    def write(key):
        result, elapsed = request("/movements", token, "POST", body, key)
        return result["id"], elapsed
    start = perf_counter()
    with ThreadPoolExecutor(max_workers=4) as workers:
        writes = list(workers.map(write, keys))
    elapsed = perf_counter() - start
    assert len(set(result for result, _ in writes)) == len(keys), "movimentos duplicados"
    assert write(keys[0])[0] == writes[0][0], "retry não preservou idempotência"
    positions = request("/inventory?" + urlencode({"variantId": variant, "locationId": location}), token)[0]["items"]
    assert len(positions) == 1 and positions[0]["quantity"] == "40", "saldo divergente"
    def read(_):
        page, ms = request("/products?" + urlencode({"q": "Benchmark " + suffix, "size": 20}), token)
        assert page["totalElements"] == 30 and len(page["items"]) == 20, "paginação divergente"
        return ms
    with ThreadPoolExecutor(max_workers=4) as workers:
        reads = list(workers.map(read, range(40)))
    pdf, pdf_ms = request("/reports/inventory?format=pdf", token, binary=True)
    assert pdf.startswith(b"%PDF-"), "relatório inválido"
    report = {"scenario": "30 produtos sintéticos; 4 clientes simultâneos; mesmo tenant; ambiente de teste",
              "writes": summary([ms for _, ms in writes]), "reads": summary(reads),
              "writesPerSecond": round(len(writes) / elapsed, 2), "inventoryPdfMs": round(pdf_ms, 2),
              "quantityAfterUniqueAndReplay": positions[0]["quantity"], "errors": 0}
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--confirm-disposable", action="store_true", required=True)
    parser.add_argument("--output", type=Path, default=Path("target/benchmark.json"))
    args = parser.parse_args()
    benchmark(args.output)
