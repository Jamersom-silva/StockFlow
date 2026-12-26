#!/usr/bin/env python3
"""Teste de restauração em segundo projeto Compose descartável, com dados sintéticos."""
import datetime as dt
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
import uuid
import zlib

SOURCE = "http://localhost:18080/api/v1"
TARGET = "http://localhost:18081/api/v1"


def call(base, path, method="GET", body=None, token=None, secret=None, key=None, binary=False):
    headers = {}
    if token:
        headers["Authorization"] = "Bearer " + token
    if secret:
        headers["X-API-Key"] = secret
    if key:
        headers["Idempotency-Key"] = key
    if body is not None:
        headers["Content-Type"] = "application/json"
        body = json.dumps(body).encode()
    with urlopen(Request(base + path, method=method, data=body, headers=headers), timeout=35) as response:
        data = response.read()
        return data if binary else json.loads(data) if data else None


def compose(project, *args, env=None):
    subprocess.run(["docker", "compose", "--project-name", project, *args], check=True, env=env, timeout=180)


def maintenance(*args, success=True):
    result = subprocess.run([sys.executable, "scripts/maintenance.py", *map(str, args)], timeout=180)
    assert (result.returncode == 0) == success, "Resultado inesperado da manutenção"


def healthy(base):
    endpoint = base.removesuffix("/api/v1") + "/actuator/health"
    for _ in range(60):
        try:
            with urlopen(endpoint, timeout=3) as response:
                if json.load(response)["status"] == "UP":
                    return
        except (OSError, URLError):
            pass
        time.sleep(2)
    raise AssertionError("API restaurada não iniciou")


def smoke():
    # Travas de segurança: este script nunca opera em projeto de produção.
    assert os.environ.get("COMPOSE_PROJECT_NAME") == "stockflow-ci"
    token = call(SOURCE, "/auth/login", "POST", {
        "email": os.environ["STOCKFLOW_BOOTSTRAP_OWNER_EMAIL"],
        "password": os.environ["STOCKFLOW_BOOTSTRAP_OWNER_PASSWORD"],
        "companyId": os.environ["STOCKFLOW_BOOTSTRAP_COMPANY_ID"],
    })["accessToken"]
    sku = "BACKUP-" + uuid.uuid4().hex[:12]
    product = call(SOURCE, "/products", "POST", {"name": "Backup smoke", "stockManaged": True,
        "trackingMode": "NONE", "initialVariant": {"sku": sku, "baseUnit": "un", "fractionalAllowed": False}}, token=token)
    variant = product["variants"][0]["id"]
    location = call(SOURCE, "/locations", token=token)["items"][0]["id"]
    call(SOURCE, "/movements", "POST", {"type": "IN", "variantId": variant, "locationId": location,
        "quantity": "5", "reason": "Backup smoke"}, token=token, key=str(uuid.uuid4()))
    expiry = (dt.datetime.now(dt.timezone.utc) + dt.timedelta(days=10)).isoformat()
    key = call(SOURCE, "/api-keys", "POST", {"label": "Backup smoke", "scopes": ["sales:write", "stock:read"], "expiresAt": expiry}, token=token)
    secret = key["secret"]
    event = {"externalEventId": "RESTORE-" + sku, "eventType": "SALE", "locationId": location, "items": [{"sku": sku, "quantity": "2"}]}
    retry = str(uuid.uuid4())
    sale = call(SOURCE, "/integrations/sales", "POST", event, secret=secret, key=retry)
    # PNG mínimo válido; a API sanitiza a imagem antes de armazená-la.
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind+data))
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 1,1,8,2,0,0,0)) + chunk(b"IDAT", zlib.compress(b"\x00\xff\x00\x00")) + chunk(b"IEND",b"")
    boundary = uuid.uuid4().hex
    blob = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"test.png\"\r\nContent-Type: image/png\r\n\r\n").encode()+png+f"\r\n--{boundary}--\r\n".encode()
    image = "/products/" + product["id"] + "/image"
    with urlopen(Request(SOURCE+image, method="PUT", data=blob, headers={"Authorization":"Bearer "+token,
        "Content-Type":"multipart/form-data; boundary="+boundary}), timeout=15) as response:
        assert response.status == 204
    expected_photo = call(SOURCE, image, token=token, binary=True)
    with tempfile.TemporaryDirectory(prefix="stockflow-restore-") as tmp:
        path = Path(tmp) / "backup"
        # Backup em operação é recusado; só após parada graciosa os três recursos são copiados.
        maintenance("backup", path, "--project", "stockflow-ci", success=False)
        compose("stockflow-ci", "stop", "api")
        maintenance("backup", path, "--project", "stockflow-ci")
        maintenance("verify", path)
        maintenance("restore", path, "--project", "stockflow-ci", "--confirm-empty", success=False)
        # Segundo banco inicializado com papéis do init.sh, sem tabelas ou credenciais anteriores.
        env = {**os.environ, "STOCKFLOW_PORT": "18081", "STOCKFLOW_JWT_INITIALIZE": "false"}
        compose("stockflow-ci-restore", "up", "-d", "--wait", "--wait-timeout", "90", "db", env=env)
        # Os comandos de manutenção herdam o projeto fornecido explicitamente; não iniciam Java.
        maintenance("restore", path, "--project", "stockflow-ci-restore", "--confirm-empty")
        compose("stockflow-ci-restore", "up", "-d", "--no-build", "api", env=env)
        healthy(TARGET)
        assert call(TARGET, "/me", token=token)["companyId"] == os.environ["STOCKFLOW_BOOTSTRAP_COMPANY_ID"]
        assert call(TARGET, image, token=token, binary=True) == expected_photo
        assert call(TARGET, "/integrations/sales", "POST", event, secret=secret, key=retry) == sale
        positions = call(TARGET, "/inventory?variantId="+variant, secret=secret)["items"]
        assert len(positions) == 1 and positions[0]["quantity"] == "3"
        assert call(TARGET, "/audit-events", token=token)["totalElements"] > 0
    print("Restore smoke OK: JWT, foto byte a byte, saldo, chave de integração, idempotência e auditoria.")


if __name__ == "__main__":
    smoke()
