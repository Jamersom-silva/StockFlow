"""Valida metadados de versão antes de empacotar ou publicar."""
import argparse
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def version():
    pom = ET.parse(ROOT / "pom.xml").getroot()
    value = pom.findtext("{http://maven.apache.org/POM/4.0.0}version")
    if not value or not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", value):
        raise ValueError("A versão Maven deve ser SemVer estável.")
    api = json.loads((ROOT / "docs/openapi.json").read_text())["info"]["version"]
    yaml = (ROOT / "src/main/resources/application.yml").read_text()
    config = re.search(r"^  version: ([0-9]+\.[0-9]+\.[0-9]+)$", yaml, flags=re.M)
    if api != value or not config or config[1] != value:
        raise ValueError("Versões Maven, configuração e contrato OpenAPI divergem.")
    return value


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag")
    args = parser.parse_args()
    current = version()
    if args.tag is not None and args.tag != "v" + current:
        parser.error("A tag precisa corresponder exatamente à versão Maven.")
    print(current)
