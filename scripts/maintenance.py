#!/usr/bin/env python3
"""Backup e recuperação coordenados para uma instalação Compose de instância única."""
import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import tarfile

ROOT = Path(__file__).resolve().parents[1]
FILES = ("database.dump", "keys.tar", "images.tar")
UUID = r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"


def command(project, *args, stdout=None, stdin=None):
    """O projeto explícito evita operar acidentalmente sobre o Compose padrão."""
    return subprocess.run(
        ["docker", "compose", "--project-name", project, *args],
        cwd=ROOT, check=True, stdout=stdout, stdin=stdin,
    )


def capture(project, *args):
    return command(project, *args, stdout=subprocess.PIPE).stdout.decode().strip()


def assert_quiescent(project):
    # Nunca interrompe a instalação por conta própria; o operador agenda a janela.
    running = set(capture(project, "ps", "--status", "running", "--services").splitlines())
    if running != {"db"}:
        raise ValueError("Pare todos os containers escritores (inclusive API) e mantenha apenas db em execução.")
    command(project, "exec", "-T", "db", "pg_isready", "-h", "127.0.0.1", "-U", "bootstrap", "-d", "stockflow",
            stdout=subprocess.DEVNULL)


def db_query(project, sql):
    return capture(project, "exec", "-T", "db", "psql", "-X", "-U", "bootstrap", "-d", "stockflow",
                   "-At", "--set=ON_ERROR_STOP=1", "-c", sql)


def volume(project, *args, stdout=None, stdin=None):
    # Usa a imagem da API e seu UID sem root. Não inicia Java nem expõe porta.
    return command(project, "run", "-T", "--rm", "--no-deps", "--entrypoint", "sh", "api", "-c",
                   *args, stdout=stdout, stdin=stdin)


def digest(path):
    if path.is_symlink() or not path.is_file():
        raise ValueError("Arquivo de backup ausente ou inválido: " + path.name)
    with path.open("rb") as stream:
        checksum = hashlib.file_digest(stream, "sha256").hexdigest()
    return {"sha256": checksum, "bytes": path.stat().st_size}


def validate_tar(path, keys=False):
    """Somente árvore privada de arquivos/diretórios normais; sem links ou escapes."""
    seen = set()
    with tarfile.open(path, "r:") as archive:
        for item in archive:
            name = PurePosixPath(item.name)
            if name.is_absolute() or ".." in name.parts or item.name.startswith("/") or item.name.startswith("-"):
                raise ValueError("Caminho inseguro no arquivo tar.")
            normalized = str(name)
            if normalized in seen or not (item.isdir() or item.isfile()) or item.mode & 0o7077:
                raise ValueError("Entrada duplicada, não regular ou não privada no arquivo tar.")
            seen.add(normalized)
            if normalized == ".":
                if not item.isdir():
                    raise ValueError("Raiz inválida no tar.")
                continue
            if keys:
                if normalized != "private.pk8" or not item.isfile() or not 1 <= item.size <= 16384:
                    raise ValueError("Conteúdo inesperado no volume de chaves.")
            elif item.isdir():
                if not re.fullmatch(UUID, normalized):
                    raise ValueError("Diretório inesperado no volume de fotos.")
            elif not re.fullmatch(UUID + "/" + UUID + r"|" + UUID + r"/upload-[0-9A-Za-z]+\.tmp", normalized):
                raise ValueError("Arquivo inesperado no volume de fotos.")
    if keys and "private.pk8" not in seen:
        raise ValueError("Chave de instalação ausente; restauração não seria segura.")


def verify(directory):
    """Verifica os três arquivos antes de qualquer escrita no destino."""
    manifest_path = directory / "manifest.json"
    if manifest_path.is_symlink() or not manifest_path.is_file() or manifest_path.stat().st_size > 16384:
        raise ValueError("Manifesto ausente ou inválido; backup incompleto.")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if manifest.get("format") != "stockflow-backup-v1" or set(manifest.get("files", {})) != set(FILES) or not re.fullmatch(r"[0-9]+(?:\.[0-9]+)*", str(manifest.get("schemaVersion", ""))):
        raise ValueError("Formato de backup desconhecido.")
    for filename in FILES:
        if digest(directory / filename) != manifest["files"][filename]:
            raise ValueError("Checksum ou tamanho divergente: " + filename)
    validate_tar(directory / "keys.tar", keys=True)
    validate_tar(directory / "images.tar")
    return manifest


def backup(project, directory):
    assert_quiescent(project)
    version = db_query(project, "SELECT version FROM stockflow.flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1")
    if not re.fullmatch(r"[0-9]+(?:\.[0-9]+)*", version):
        raise ValueError("Histórico de migração não encontrado.")
    # Não sobrescreve backup existente. O manifesto é gravado por último.
    directory.mkdir(mode=0o700, parents=False, exist_ok=False)
    with (directory / "database.dump").open("xb") as stream:
        command(project, "exec", "-T", "db", "pg_dump", "-U", "bootstrap", "-d", "stockflow",
                "--format=custom", "--schema=stockflow", stdout=stream)
    for filename, path in (("keys.tar", "/app/keys"), ("images.tar", "/app/images")):
        with (directory / filename).open("xb") as stream:
            volume(project, f"exec tar -C {path} -cf - .", stdout=stream)
    assert_quiescent(project)
    validate_tar(directory / "keys.tar", keys=True)
    validate_tar(directory / "images.tar")
    manifest = {"format": "stockflow-backup-v1", "schemaVersion": version,
                "createdAt": dt.datetime.now(dt.timezone.utc).isoformat(),
                "files": {name: digest(directory / name) for name in FILES}}
    with (directory / "manifest.json").open("x", encoding="utf-8") as stream:
        json.dump(manifest, stream, indent=2)
        stream.write("\n")
    verify(directory)
    print("Backup verificado. Mantenha o diretório cifrado e privado.")


def restore(project, directory):
    verify(directory)
    assert_quiescent(project)
    # Bancos com tabelas ou volumes com arquivos são recusados, mesmo com confirmação.
    count = db_query(project, "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='stockflow'")
    if count != "0":
        raise ValueError("Banco de destino não está vazio. Use um novo projeto Compose.")
    volume(project, 'test -z "$(find /app/keys /app/images -mindepth 1 -print -quit)"')
    # Revalida a fronteira imediatamente antes da primeira escrita; não restaura sobre produção.
    assert_quiescent(project)
    with (directory / "database.dump").open("rb") as stream:
        command(project, "exec", "-T", "db", "pg_restore", "-U", "bootstrap", "-d", "stockflow",
                "--clean", "--if-exists", "--single-transaction", "--exit-on-error", stdin=stream)
    for filename, path in (("keys.tar", "/app/keys"), ("images.tar", "/app/images")):
        with (directory / filename).open("rb") as stream:
            volume(project, f"exec tar -C {path} -xpf -", stdin=stream)
    assert_quiescent(project)
    print("Restauração concluída. API continua parada; revise credenciais e valide antes de expor a rede.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    subs = parser.add_subparsers(dest="action", required=True)
    for action in ("backup", "restore", "verify"):
        sub = subs.add_parser(action)
        sub.add_argument("directory", type=Path)
        if action != "verify":
            sub.add_argument("--project", required=True)
        if action == "restore":
            sub.add_argument("--confirm-empty", action="store_true", required=True)
    opts = parser.parse_args()
    os.umask(0o077)
    if opts.action != "verify" and not re.fullmatch(r"[a-z0-9][a-z0-9_-]*", opts.project):
        parser.error("Nome de projeto Compose inválido.")
    try:
        directory = opts.directory.absolute()
        if opts.action == "verify":
            print("Backup íntegro:", verify(directory)["schemaVersion"])
        elif opts.action == "backup":
            backup(opts.project, directory)
        else:
            restore(opts.project, directory)
    except (ValueError, OSError, subprocess.CalledProcessError, tarfile.TarError, KeyError, TypeError) as error:
        print("Operação interrompida. Não inicie uma restauração parcial; preserve o original e revise o destino.",
              file=sys.stderr)
        # Saída não inclui credenciais nem conteúdo dos arquivos.
        print(str(error), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
