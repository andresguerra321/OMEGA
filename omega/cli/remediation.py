"""Build reviewable single-file changes and optionally open a draft pull request."""

import argparse
import base64
import difflib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
from urllib.parse import quote
from uuid import uuid4

from yaml import YAMLError

from cicd_docker_scanner import safe_load_yaml_bounded
from repo_scanner import _redact_inline_secrets

ACTION = re.compile(r"([A-Za-z0-9_-]+/[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)*)@([A-Za-z0-9_.\-/]+)")
VERSION = re.compile(r"[0-9][A-Za-z0-9._+!-]{0,100}")
REPOSITORY = re.compile(r"[A-Za-z0-9_-]+/[A-Za-z0-9_.-]+")
WORKFLOW = re.compile(r"\.github/workflows/[A-Za-z0-9_.-]+\.ya?ml")
REQUIREMENTS = re.compile(r"(?:[A-Za-z0-9_.-]+/)*requirements[A-Za-z0-9_.-]*\.txt")
MAX_SOURCE_BYTES = 512 * 1024


def configure_parser(parser: argparse.ArgumentParser) -> None:
    parser.add_argument("path", help="Manifiesto o workflow relativo al repositorio actual")
    kinds = parser.add_mutually_exclusive_group(required=True)
    kinds.add_argument("--action", help="Acción y referencia actual, por ejemplo owner/action@v1")
    kinds.add_argument("--package", help="Dependencia PyPI y pin actual, por ejemplo requests==2.32.3")
    parser.add_argument("--to", required=True, help="SHA de 40 caracteres o versión de destino")
    parser.add_argument("--open-pr", metavar="OWNER/REPO", help="Publicar el cambio como PR borrador usando gh")
    parser.add_argument("--base", help="Rama base del PR borrador")


def _pin_action(path: str, source: str, old: str, target: str) -> str:
    if not WORKFLOW.fullmatch(path) or not ACTION.fullmatch(old) or not re.fullmatch(r"[0-9a-f]{40}", target):
        raise ValueError("Indica un workflow, una acción con referencia y un SHA de 40 caracteres.")
    try:
        document = safe_load_yaml_bounded(source)
    except YAMLError as exc:
        raise ValueError("El workflow contiene YAML inválido.") from exc
    jobs = document.get("jobs") if isinstance(document, dict) else None
    if not isinstance(jobs, dict):
        raise ValueError("El workflow no tiene trabajos válidos.")
    nodes = [
        node for job in jobs.values() if isinstance(job, dict)
        for node in [job, *(job["steps"] if isinstance(job.get("steps"), list) else [])]
        if isinstance(node, dict) and node.get("uses") == old
    ]
    name = old.split("@", 1)[0]
    expression = re.compile(r"(^[ \t]*(?:-[ \t]+)?uses:[ \t]*)([\"']?)" + re.escape(old)
                            + r"\2(?=[ \t]*(?:#.*)?\r?$)", re.MULTILINE)
    patched, count = expression.subn(lambda match: match[1] + match[2] + name + "@" + target + match[2], source)
    if not count or count != len(nodes):
        raise ValueError("La referencia no coincide de forma inequívoca con el workflow.")
    return patched


def _update_requirement(path: str, source: str, old: str, target: str) -> str:
    name, separator, current = old.partition("==")
    if (not REQUIREMENTS.fullmatch(path) or not separator or not re.fullmatch(r"[A-Za-z0-9_.-]+", name)
            or not VERSION.fullmatch(current) or not VERSION.fullmatch(target)):
        raise ValueError("Indica un requirements*.txt, un paquete fijado con == y una versión exacta.")
    expression = re.compile(r"(^[ \t]*" + re.escape(name + "==") + ")" + re.escape(current)
                            + r"(?=[ \t]*(?:#.*)?\r?$)", re.IGNORECASE | re.MULTILINE)
    patched, count = expression.subn(lambda match: match[1] + target, source)
    if count != 1:
        raise ValueError("Debe existir un único pin directo para esa versión en el manifiesto.")
    return patched


def _github_api(endpoint: str, method: str = "GET", payload: dict | None = None) -> dict:
    command = ["gh", "api", "--method", method, endpoint]
    if payload is not None:
        command += ["--input", "-"]
    result = subprocess.run(
        command, input=json.dumps(payload) if payload is not None else None, encoding="utf-8",
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, check=False, timeout=30,
        env={**os.environ, "GH_PROMPT_DISABLED": "1"},
    )
    if result.returncode:
        raise ValueError(f"GitHub rechazó o no pudo completar {method}. Revisa la sesión y los permisos de gh.")
    return json.loads(result.stdout)


def _draft_pr(repo: str, base: str, path: str, original: bytes, patched: bytes) -> str:
    if not REPOSITORY.fullmatch(repo) or repo.endswith(("/.", "/..")):
        raise ValueError("Indica un repositorio en formato propietario/repositorio.")
    if not re.fullmatch(r"[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)*", base) or ".." in base:
        raise ValueError("La rama base contiene caracteres no admitidos.")
    root = f"repos/{repo}"
    branch = _github_api(f"{root}/branches/{quote(base, safe='')}")
    base_sha = branch["commit"]["sha"]
    endpoint = f"{root}/contents/{quote(path)}"
    current = _github_api(f"{endpoint}?ref={base_sha}")
    if current.get("encoding") != "base64" or base64.b64decode(current["content"]) != original:
        raise ValueError("El archivo local difiere de la rama base de GitHub.")
    name = f"omega-remediation-{uuid4().hex[:10]}"
    _github_api(f"{root}/git/refs", "POST", {"ref": f"refs/heads/{name}", "sha": base_sha})
    try:
        _github_api(endpoint, "PUT", {
            "message": "chore: aplicar propuesta de seguridad de OMEGA",
            "content": base64.b64encode(patched).decode("ascii"), "branch": name, "sha": current["sha"],
        })
        pr = _github_api(f"{root}/pulls", "POST", {
            "head": name, "base": base, "draft": True, "title": "Propuesta de seguridad de OMEGA",
            "body": "Revisa el cambio y ejecuta las verificaciones del proyecto antes de fusionarlo.",
        })
    except (ValueError, subprocess.SubprocessError, OSError) as exc:
        raise ValueError(f"La rama {name} se creó. Revisa su estado en GitHub antes de reintentar.") from exc
    return pr["html_url"]


def propose(args: argparse.Namespace) -> str:
    path = PurePosixPath(args.path.replace("\\", "/"))
    if path.is_absolute() or ".." in path.parts:
        raise ValueError("Usa una ruta relativa dentro del repositorio.")
    source_path = Path(path)
    if source_path.resolve() != Path.cwd().resolve() / source_path:
        raise ValueError("El archivo debe estar dentro del repositorio y sin enlaces simbólicos.")
    with source_path.open("rb") as source_file:
        original = source_file.read(MAX_SOURCE_BYTES + 1)
    if len(original) > MAX_SOURCE_BYTES or b"\x00" in original:
        raise ValueError("El archivo excede el tamaño admitido o contiene datos binarios.")
    source = original.decode("utf-8")
    changed = (_pin_action(path.as_posix(), source, args.action, args.to) if args.action
               else _update_requirement(path.as_posix(), source, args.package, args.to))
    if source == changed:
        raise ValueError("El archivo ya contiene el valor de destino.")
    patch = "".join(difflib.unified_diff(
        source.splitlines(keepends=True), changed.splitlines(keepends=True),
        fromfile=f"a/{path}", tofile=f"b/{path}", n=0,
    ))
    if _redact_inline_secrets(patch) != patch:
        raise ValueError("El cambio incluye una línea con posible credencial. Revísala localmente.")
    if args.open_pr:
        if not args.base:
            raise ValueError("Para abrir un PR indica la rama con --base.")
        return _draft_pr(args.open_pr, args.base, path.as_posix(), original, changed.encode("utf-8")) + "\n"
    if args.base:
        raise ValueError("--base requiere --open-pr.")
    return patch
