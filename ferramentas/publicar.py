#!/usr/bin/env python3
"""Põe um APK pronto na pasta apk/ e escreve o apk/versao.json, que o aplicativo lê para saber se saiu versão nova.

Uso:
    python3 ferramentas/publicar.py app/build/outputs/apk/debug/app-debug.apk
    python3 ferramentas/publicar.py --falta    # diz "sim" se a versão do código ainda não está em apk/

O número, o nome e o formato da troca vêm do código; as novidades, da entrada dessa versão em VERSOES.md.
O APK anterior sai da pasta. O outro lado é app/src/main/java/br/com/bastao/Update.kt.
"""
import hashlib
import json
import re
import shutil
import sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent
APK = RAIZ / "apk"
MAX_NOVIDADES = 6


def acha(arquivo: str, padrao: str) -> str:
    achado = re.search(padrao, (RAIZ / arquivo).read_text(encoding="utf-8"), re.M)
    if not achado:
        sys.exit(f"Não achei {padrao!r} em {arquivo}")
    return achado.group(1)


def novidades(versao: str) -> list[str]:
    texto = (RAIZ / "VERSOES.md").read_text(encoding="utf-8")
    parte = re.search(rf"^## {re.escape(versao)} .*?\n(.*?)(?=^## |\Z)", texto, re.M | re.S)
    if not parte:
        sys.exit(f"VERSOES.md não tem a entrada da versão {versao}")
    linhas = re.findall(r"^- (.+)$", parte.group(1), re.M)
    limpas = [re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", linha).replace("**", "").replace("`", "") for linha in linhas]
    return limpas[:MAX_NOVIDADES]


def do_codigo() -> dict:
    return {
        "codigo": int(acha("app/build.gradle.kts", r"versionCode = (\d+)")),
        "versao": acha("app/build.gradle.kts", r'versionName = "([^"]+)"'),
        "formato": int(acha("app/src/main/java/br/com/bastao/Envelope.kt", r"const val VERSION = (\d+)")),
    }


def publicada() -> dict:
    try:
        return json.loads((APK / "versao.json").read_text(encoding="utf-8"))
    except FileNotFoundError:
        return {}


def main() -> None:
    codigo = do_codigo()
    if sys.argv[1:] == ["--falta"]:
        print("sim" if publicada().get("codigo") != codigo["codigo"] else "nao")
        return
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    conteudo = Path(sys.argv[1]).read_bytes()
    nome = f"bastao-{codigo['versao']}.apk"
    APK.mkdir(exist_ok=True)
    for antigo in APK.glob("bastao-*.apk"):
        antigo.unlink()
    shutil.copyfile(sys.argv[1], APK / nome)
    info = {
        **codigo,
        "arquivo": nome,
        "sha256": hashlib.sha256(conteudo).hexdigest(),
        "tamanho": len(conteudo),
        "novidades": novidades(codigo["versao"]),
    }
    (APK / "versao.json").write_text(json.dumps(info, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"{nome}: {info['tamanho']} bytes, SHA-256 {info['sha256']}")


if __name__ == "__main__":
    main()
