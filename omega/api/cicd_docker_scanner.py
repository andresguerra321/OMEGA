"""Analizador estático en RAM de pipelines CI/CD (GitHub Actions) y contenedores (Dockerfile) — Fase D1.

Garantías de seguridad (docs/threat_model_repo_scanner.md):
- Cero ejecución de código, shells o acciones.
- Cargador YAML endurecido contra bombas de alias (Billion Laughs), anidamiento profundo y exceso de nodos.
- Metadatos deterministas con guías de corrección de 3 pasos en español.
"""

from __future__ import annotations

import re
from typing import Any
import yaml

MAX_YAML_BYTES = 524_288  # 512 KiB por archivo YAML de workflow
MAX_YAML_LINES = 10_000
MAX_YAML_NODES = 5_000
MAX_YAML_DEPTH = 30
MAX_YAML_ALIASES = 30
MAX_ANCHOR_CHAIN_DEPTH = 1

_SHA40_RE = re.compile(r"^[0-9a-fA-F]{40}$")
_DOCKER_DIGEST_RE = re.compile(r"@sha256:[0-9a-fA-F]{64}$")

_GHA_WORKFLOW_PATH_RE = re.compile(r"(?:^|/)\.github/workflows/[^/]+\.ya?ml$", re.IGNORECASE)

_UNTRUSTED_GHA_EXPR_RE = re.compile(
    r"\$\{\{[^}]*\b(?:"
    r"github\.head_ref|"
    r"github\.event\.issue\.(?:title|body)|"
    r"github\.event\.pull_request\.(?:title|body|head\.ref|head\.label|head\.repo\.default_branch)|"
    r"github\.event\.(?:comment|review|review_comment)\.body|"
    r"github\.event\.discussion\.(?:title|body)|"
    r"github\.event\.head_commit\.(?:message|author\.[A-Za-z_]+)|"
    r"github\.event\.commits\[[^\]]*\]\.(?:message|author\.[A-Za-z_]+)|"
    r"github\.event\.pages\[[^\]]*\]\.[A-Za-z_]+"
    r")\b[^}]*\}\}",
    re.IGNORECASE,
)

_PRT_UNTRUSTED_REF_RE = re.compile(
    r"(?:github\.event\.pull_request\.head\.(?:sha|ref)|github\.head_ref|refs/pull/)",
    re.IGNORECASE,
)

_DOCKER_CURL_PIPE_RE = re.compile(
    r"\b(?:curl|wget)\b[^|]*\|\s*(?:sudo\s+)?(?:/usr/bin/|/bin/)?(?:ba|a|z|da|k)?sh\b",
    re.IGNORECASE,
)

_REMOTE_URL_TOKEN_RE = re.compile(r"^[\"']?https?://", re.IGNORECASE)


class YamlSafetyLimitError(ValueError):
    """Se lanza cuando un documento YAML excede los límites defensivos en memoria."""


class SafeBoundedYamlLoader(yaml.SafeLoader):
    """SafeLoader endurecido con cuotas estrictas de nodos, profundidad y alias contra bombas YAML."""

    def __init__(self, stream: str) -> None:
        super().__init__(stream)
        self._node_count = 0
        self._current_depth = 0
        self._alias_count = 0
        self._active_anchor_depth = 0

    def compose_node(self, parent: Any, index: Any) -> Any:
        self._node_count += 1
        if self._node_count > MAX_YAML_NODES:
            raise YamlSafetyLimitError(
                f"El archivo YAML supera el límite defensivo de {MAX_YAML_NODES} nodos."
            )

        self._current_depth += 1
        if self._current_depth > MAX_YAML_DEPTH:
            self._current_depth -= 1
            raise YamlSafetyLimitError(
                f"El archivo YAML supera la profundidad máxima permitida ({MAX_YAML_DEPTH})."
            )

        entered_anchor = False
        try:
            if self.check_event(yaml.AliasEvent):
                self._alias_count += 1
                if self._alias_count > MAX_YAML_ALIASES:
                    raise YamlSafetyLimitError(
                        f"El archivo YAML supera el máximo de {MAX_YAML_ALIASES} referencias alias."
                    )
                if self._active_anchor_depth >= MAX_ANCHOR_CHAIN_DEPTH:
                    raise YamlSafetyLimitError(
                        "Se bloqueó encadenamiento recursivo/multiplicativo de anclas YAML (posible bomba de alias)."
                    )
            else:
                ev = self.peek_event()
                if getattr(ev, "anchor", None) is not None:
                    self._active_anchor_depth += 1
                    entered_anchor = True

            return super().compose_node(parent, index)
        finally:
            if entered_anchor:
                self._active_anchor_depth -= 1
            self._current_depth -= 1


CICD_DOCKER_RULE_METADATA: dict[str, dict[str, str]] = {
    "GHA-UNPINNED-ACTION-01": {
        "title": "Acción de GitHub Actions no fijada a un commit SHA completo",
        "category": "A08:2021 Software and Data Integrity Failures",
        "cwe": "CWE-829",
        "severity": "MEDIUM",
    },
    "GHA-PRT-CHECKOUT-01": {
        "title": "Checkout de código no confiable bajo trigger pull_request_target",
        "category": "A08:2021 Software and Data Integrity Failures",
        "cwe": "CWE-829",
        "severity": "CRITICAL",
    },
    "GHA-EXPR-INJECTION-01": {
        "title": "Interpolación directa de contexto externo en script de GitHub Actions",
        "category": "A03:2021 Injection",
        "cwe": "CWE-78",
        "severity": "HIGH",
    },
    "GHA-PERMS-BROAD-01": {
        "title": "Permisos de GITHUB_TOKEN excesivos o ausentes en el workflow",
        "category": "A01:2021 Broken Access Control",
        "cwe": "CWE-250",
        "severity": "MEDIUM",
    },
    "DOCKER-CURL-PIPE-SH-01": {
        "title": "Descarga remota canalizada directamente a shell en Dockerfile",
        "category": "A08:2021 Software and Data Integrity Failures",
        "cwe": "CWE-494",
        "severity": "HIGH",
    },
    "DOCKER-ROOT-USER-01": {
        "title": "Imagen de contenedor configurada para ejecutarse como root",
        "category": "A05:2021 Security Misconfiguration",
        "cwe": "CWE-250",
        "severity": "MEDIUM",
    },
    "DOCKER-LATEST-TAG-01": {
        "title": "Imagen base de contenedor sin versión fija o con etiqueta :latest",
        "category": "A08:2021 Software and Data Integrity Failures",
        "cwe": "CWE-829",
        "severity": "LOW",
    },
    "DOCKER-ADD-REMOTE-01": {
        "title": "Instrucción ADD con URL remota sin verificación de checksum",
        "category": "A08:2021 Software and Data Integrity Failures",
        "cwe": "CWE-494",
        "severity": "MEDIUM",
    },
}


def safe_load_yaml_bounded(text: str) -> Any:
    """Parsea YAML en memoria usando SafeBoundedYamlLoader con límites estrictos."""
    raw_bytes = len(text.encode("utf-8", errors="replace"))
    if raw_bytes > MAX_YAML_BYTES:
        raise YamlSafetyLimitError(
            f"El archivo YAML ({raw_bytes} bytes) supera el límite de {MAX_YAML_BYTES} bytes."
        )
    if text.count("\n") + 1 > MAX_YAML_LINES:
        raise YamlSafetyLimitError(
            f"El archivo YAML supera el límite de {MAX_YAML_LINES} líneas."
        )
    loader = SafeBoundedYamlLoader(text)
    try:
        return loader.get_single_data()
    finally:
        loader.dispose()


def is_github_actions_workflow_path(rel_path: str) -> bool:
    clean = rel_path.replace("\\", "/")
    return bool(_GHA_WORKFLOW_PATH_RE.search(clean))


def is_dockerfile_path(rel_path: str) -> bool:
    base = rel_path.replace("\\", "/").rsplit("/", 1)[-1].lower()
    return (
        base in ("dockerfile", "containerfile")
        or base.startswith(("dockerfile.", "containerfile."))
        or base.endswith((".dockerfile", ".containerfile"))
    )


def _find_line_number(lines: list[str], needle: str, start_from: int = 1) -> int:
    clean_needle = needle.strip()
    if not clean_needle:
        return 1
    for idx in range(max(1, start_from) - 1, len(lines)):
        if clean_needle in lines[idx]:
            return idx + 1
    for idx, line in enumerate(lines):
        if clean_needle in line:
            return idx + 1
    return 1


def _has_pull_request_target_trigger(triggers: Any) -> bool:
    if isinstance(triggers, str):
        return triggers.strip() == "pull_request_target"
    if isinstance(triggers, list):
        return any(str(item).strip() == "pull_request_target" for item in triggers)
    if isinstance(triggers, dict):
        return "pull_request_target" in triggers
    return False


def _is_action_pinned(uses_value: str) -> bool:
    val = uses_value.strip()
    if not val or val.startswith(("./", ".\\")):
        return True
    if val.startswith("docker://"):
        return bool(_DOCKER_DIGEST_RE.search(val))
    if "@" not in val:
        return False
    _, ref = val.rsplit("@", 1)
    return bool(_SHA40_RE.match(ref.strip()))


def _permissions_has_broad_write(perms: Any, *, is_top_level: bool, job_count: int) -> tuple[bool, str, str]:
    if isinstance(perms, str):
        norm = perms.strip().lower()
        if norm == "write-all":
            return True, "HIGH", "permissions: write-all"
        return False, "MEDIUM", ""
    if isinstance(perms, dict):
        lowered = {str(k).strip().lower(): str(v).strip().lower() for k, v in perms.items()}
        if is_top_level and job_count > 1 and lowered.get("contents") == "write":
            return True, "MEDIUM", "permissions.contents: write (global)"
        write_scopes = [k for k, v in lowered.items() if v == "write"]
        if len(write_scopes) >= 4:
            return True, "MEDIUM", f"permissions con {len(write_scopes)} ámbitos en write"
    return False, "MEDIUM", ""


def scan_github_actions_workflow(
    rel_path: str,
    text: str,
    *,
    allow_standalone_filename: bool = False,
) -> tuple[list[dict[str, Any]], list[str]]:
    """Analiza un workflow de GitHub Actions y devuelve (hallazgos, limitaciones)."""
    clean_path = rel_path.replace("\\", "/")
    if not is_github_actions_workflow_path(clean_path) and not allow_standalone_filename:
        return [], []

    limitations: list[str] = []
    try:
        doc = safe_load_yaml_bounded(text)
    except YamlSafetyLimitError as exc:
        limitations.append(f"YAML omitido en {clean_path}: {exc}")
        return [], limitations
    except yaml.YAMLError:
        if is_github_actions_workflow_path(clean_path):
            limitations.append(f"No se pudo parsear la sintaxis YAML en {clean_path}.")
        return [], limitations

    if not isinstance(doc, dict):
        return [], limitations

    jobs = doc.get("jobs")
    triggers = doc.get("on") if "on" in doc else doc.get(True)
    if not isinstance(jobs, dict):
        return [], limitations
    if allow_standalone_filename and not is_github_actions_workflow_path(clean_path) and triggers is None:
        return [], limitations

    lines = text.splitlines()
    findings: list[dict[str, Any]] = []
    has_prt = _has_pull_request_target_trigger(triggers)

    # 1. Evaluación de permisos (GHA-PERMS-BROAD-01)
    top_has_perms = "permissions" in doc
    top_perms = doc.get("permissions")
    job_dicts = [(str(jid), jbody) for jid, jbody in jobs.items() if isinstance(jbody, dict)]

    if top_has_perms:
        broad, sev, ev = _permissions_has_broad_write(
            top_perms, is_top_level=True, job_count=len(job_dicts)
        )
        if broad:
            line_no = _find_line_number(lines, "permissions")
            findings.append(
                {
                    "rule_id": "GHA-PERMS-BROAD-01",
                    "severity": sev,
                    "confidence": 0.92,
                    "evidence": ev,
                    "location": f"{clean_path}:{line_no}",
                    "explanation": (
                        "El workflow concede permisos de escritura amplios a GITHUB_TOKEN a nivel global. "
                        "Corrección: 1) Declara `permissions: contents: read` en la raíz del workflow. "
                        "2) Otorga permisos de escritura específicos únicamente en el job que los requiera. "
                        "3) Verifica que ningún paso externo reciba credenciales con privilegios innecesarios."
                    ),
                }
            )
    else:
        jobs_missing_perms = [jid for jid, jbody in job_dicts if "permissions" not in jbody]
        if jobs_missing_perms:
            line_no = _find_line_number(lines, "jobs:")
            findings.append(
                {
                    "rule_id": "GHA-PERMS-BROAD-01",
                    "severity": "MEDIUM",
                    "confidence": 0.85,
                    "evidence": f"Sin bloque permissions en raíz ni en job '{jobs_missing_perms[0]}'",
                    "location": f"{clean_path}:{line_no}",
                    "explanation": (
                        "El workflow no restringe explícitamente los permisos de GITHUB_TOKEN. "
                        "Corrección: 1) Añade `permissions: contents: read` en la raíz del archivo YAML. "
                        "2) Declara permisos mínimos por job cuando sea necesario publicar artefactos o SARIF. "
                        "3) Configura los permisos predeterminados del repositorio en modo solo lectura."
                    ),
                }
            )

    # 2. Evaluación por job y por paso
    search_cursor = 1
    for job_id, job_body in job_dicts:
        job_cursor = _find_line_number(lines, f"{job_id}:", search_cursor)
        search_cursor = job_cursor

        if "permissions" in job_body:
            broad, sev, ev = _permissions_has_broad_write(
                job_body.get("permissions"), is_top_level=False, job_count=1
            )
            if broad:
                p_line = _find_line_number(lines, "permissions", job_cursor)
                findings.append(
                    {
                        "rule_id": "GHA-PERMS-BROAD-01",
                        "severity": sev,
                        "confidence": 0.92,
                        "evidence": f"job '{job_id}': {ev}",
                        "location": f"{clean_path}:{p_line}",
                        "explanation": (
                            f"El job '{job_id}' solicita permisos excesivos para GITHUB_TOKEN. "
                            "Corrección: 1) Sustituye `write-all` por los ámbitos estrictamente necesarios. "
                            "2) Separa los pasos de compilación y publicación en jobs distintos. "
                            "3) Revisa los permisos efectivos registrados en la bitácora del job."
                        ),
                    }
                )

        steps = job_body.get("steps")
        if not isinstance(steps, list):
            continue

        step_cursor = job_cursor
        for step in steps:
            if not isinstance(step, dict):
                continue

            uses_raw = step.get("uses")
            if isinstance(uses_raw, str) and uses_raw.strip():
                uses_val = uses_raw.strip()
                step_line = _find_line_number(lines, uses_val, step_cursor)
                step_cursor = step_line

                if not _is_action_pinned(uses_val):
                    findings.append(
                        {
                            "rule_id": "GHA-UNPINNED-ACTION-01",
                            "severity": "MEDIUM",
                            "confidence": 0.95,
                            "evidence": f"uses: {uses_val[:200]}",
                            "location": f"{clean_path}:{step_line}",
                            "explanation": (
                                f"La acción '{uses_val}' usa una etiqueta o rama mutable en lugar de un commit SHA completo de 40 caracteres. "
                                "Corrección: 1) Fija la acción al hash SHA completo del commit auditado (ej. `owner/repo@<40-hex> # vX.Y.Z`). "
                                "2) Habilita actualizaciones revisadas de hashes con Dependabot para github-actions. "
                                "3) Evita referencias flotantes como `@main`, `@master` o etiquetas mayores sin hash."
                            ),
                        }
                    )

                with_block = step.get("with")
                if has_prt and "actions/checkout" in uses_val.lower() and isinstance(with_block, dict):
                    ref_val = str(with_block.get("ref", "") or "")
                    repo_val = str(with_block.get("repository", "") or "")
                    combined_ref = f"{ref_val} {repo_val}".strip()
                    if _PRT_UNTRUSTED_REF_RE.search(combined_ref):
                        ref_line = _find_line_number(lines, ref_val or uses_val, step_line)
                        findings.append(
                            {
                                "rule_id": "GHA-PRT-CHECKOUT-01",
                                "severity": "CRITICAL",
                                "confidence": 0.97,
                                "evidence": f"pull_request_target + checkout ref: {ref_val[:180]}",
                                "location": f"{clean_path}:{ref_line}",
                                "explanation": (
                                    "El workflow se ejecuta con `pull_request_target` (con acceso a secretos y token privilegiado) "
                                    "y hace checkout explícito del código no confiable del fork/PR. "
                                    "Corrección: 1) Cambia el evento a `pull_request` para compilar y probar cambios de PR sin secretos. "
                                    "2) Si necesitas `pull_request_target`, nunca hagas checkout de `pull_request.head.sha` ni ejecutes scripts del PR. "
                                    "3) Aísla cualquier procesamiento de artefactos de PR en un flujo de dos etapas sin credenciales."
                                ),
                            }
                        )

            run_script = step.get("run")
            with_script = (
                step.get("with", {}).get("script")
                if isinstance(step.get("with"), dict)
                else None
            )
            for script_source in (run_script, with_script):
                if not isinstance(script_source, str) or not script_source.strip():
                    continue
                expr_match = _UNTRUSTED_GHA_EXPR_RE.search(script_source)
                if expr_match:
                    matched_expr = expr_match.group(0)
                    expr_line = _find_line_number(lines, matched_expr, step_cursor)
                    findings.append(
                        {
                            "rule_id": "GHA-EXPR-INJECTION-01",
                            "severity": "HIGH",
                            "confidence": 0.94,
                            "evidence": matched_expr[:200],
                            "location": f"{clean_path}:{expr_line}",
                            "explanation": (
                                f"Se interpola directamente `{matched_expr}` dentro de un bloque ejecutable, permitiendo inyección de comandos desde títulos, ramas o comentarios. "
                                "Corrección: 1) Pasa el valor mediante una variable de entorno del paso (`env: PR_VALUE: ${{ ... }}`). "
                                "2) Referencia la variable entre comillas dobles en shell (`\"$PR_VALUE\"`) sin evaluación directa. "
                                "3) Valida el formato esperado antes de utilizarlo en comandos posteriores."
                            ),
                        }
                    )
                if (
                    has_prt
                    and re.search(r"\b(?:git\s+checkout|gh\s+pr\s+checkout)\b", script_source)
                    and (
                        _PRT_UNTRUSTED_REF_RE.search(script_source)
                        or "github.event.number" in script_source
                        or "pull_request.number" in script_source
                    )
                ):
                    prt_line = _find_line_number(lines, "checkout", step_cursor)
                    findings.append(
                        {
                            "rule_id": "GHA-PRT-CHECKOUT-01",
                            "severity": "CRITICAL",
                            "confidence": 0.95,
                            "evidence": "pull_request_target + git/gh checkout de PR en script run",
                            "location": f"{clean_path}:{prt_line}",
                            "explanation": (
                                "El bloque `run` descarga y cambia a la rama del Pull Request dentro de un workflow `pull_request_target`. "
                                "Corrección: 1) Migra las pruebas de código a un workflow activado por `pull_request`. "
                                "2) Elimina el checkout manual del head del PR en contextos con acceso a secretos. "
                                "3) Restringe `GITHUB_TOKEN` a solo lectura."
                            ),
                        }
                    )

    return findings, limitations


def _iter_dockerfile_instructions(text: str) -> list[tuple[int, str, str]]:
    """Une líneas continuadas con '\\' y devuelve (línea_inicial, INSTRUCCIÓN, argumentos)."""
    instructions: list[tuple[int, str, str]] = []
    acc: list[str] = []
    start_line = 1

    for idx, raw_line in enumerate(text.splitlines(), start=1):
        stripped = raw_line.strip()
        if not acc:
            if not stripped or stripped.startswith("#"):
                continue
            start_line = idx
        else:
            if stripped.startswith("#"):
                continue

        if stripped.endswith("\\") and not stripped.endswith("\\\\"):
            acc.append(stripped[:-1].strip())
            continue

        acc.append(stripped)
        full = " ".join(part for part in acc if part).strip()
        acc = []
        if not full:
            continue
        parts = full.split(None, 1)
        instr = parts[0].upper()
        args = parts[1].strip() if len(parts) > 1 else ""
        instructions.append((start_line, instr, args))

    if acc:
        full = " ".join(part for part in acc if part).strip()
        if full:
            parts = full.split(None, 1)
            instructions.append((start_line, parts[0].upper(), parts[1].strip() if len(parts) > 1 else ""))

    return instructions


def _parse_from_instruction(args: str) -> tuple[str, str | None]:
    tokens = args.split()
    filtered = [tok for tok in tokens if not tok.startswith("--")]
    if not filtered:
        return "", None
    image_ref = filtered[0]
    alias: str | None = None
    if len(filtered) >= 3 and filtered[1].upper() == "AS":
        alias = filtered[2].strip()
    return image_ref, alias


def _is_unpinned_or_latest_image(image_ref: str, known_aliases: set[str]) -> bool:
    clean = image_ref.strip().strip("\"'")
    if not clean:
        return False
    lower = clean.lower()
    if lower == "scratch" or lower in known_aliases:
        return False
    if "@sha256:" in lower:
        return False
    # Si toda la referencia es un ARG dinámico sin fallback a latest, no inventar falso positivo
    if clean.startswith("$") and "latest" not in lower:
        return False
    last_segment = clean.rsplit("/", 1)[-1]
    if ":" not in last_segment:
        return True
    _, tag = last_segment.split(":", 1)
    tag_lower = tag.strip().lower()
    if not tag_lower or tag_lower == "latest" or ":-latest}" in tag_lower or ":latest}" in tag_lower:
        return True
    return False


def _extract_add_sources(args: str) -> tuple[bool, list[str]]:
    has_checksum = "--checksum=sha256:" in args.lower()
    stripped = args.strip()
    tokens = [tok for tok in stripped.split() if not tok.startswith("--")]
    if not tokens:
        return has_checksum, []
    rest = " ".join(tokens).strip()
    if rest.startswith("[") and rest.endswith("]"):
        raw_items = [item.strip().strip("\"'") for item in rest[1:-1].split(",")]
        return has_checksum, raw_items[:-1] if len(raw_items) > 1 else raw_items
    return has_checksum, tokens[:-1] if len(tokens) > 1 else tokens


def scan_dockerfile(rel_path: str, text: str) -> list[dict[str, Any]]:
    """Analiza estáticamente un Dockerfile/Containerfile multi-stage."""
    if not is_dockerfile_path(rel_path):
        return []

    clean_path = rel_path.replace("\\", "/")
    instructions = _iter_dockerfile_instructions(text)
    if not instructions:
        return []

    findings: list[dict[str, Any]] = []
    known_aliases: set[str] = set()
    stages: list[dict[str, Any]] = []
    current_stage: dict[str, Any] | None = None

    for line_no, instr, args in instructions:
        if instr == "FROM":
            image_ref, alias = _parse_from_instruction(args)
            if _is_unpinned_or_latest_image(image_ref, known_aliases):
                findings.append(
                    {
                        "rule_id": "DOCKER-LATEST-TAG-01",
                        "severity": "LOW",
                        "confidence": 0.93,
                        "evidence": f"FROM {args[:180]}",
                        "location": f"{clean_path}:{line_no}",
                        "explanation": (
                            f"La imagen base '{image_ref}' carece de versión inmutable o usa `:latest`, haciendo que las compilaciones no sean reproducibles. "
                            "Corrección: 1) Fija una versión explícita y mantenida o un digest `@sha256:...`. "
                            "2) Programa revisiones periódicas de imágenes base en CI. "
                            "3) Reconstruye la imagen y verifica su huella antes del despliegue."
                        ),
                    }
                )
            current_stage = {
                "from_line": line_no,
                "image": image_ref,
                "last_user": None,
                "last_user_line": None,
            }
            stages.append(current_stage)
            if alias:
                known_aliases.add(alias.lower())

        elif instr == "RUN":
            match = _DOCKER_CURL_PIPE_RE.search(args)
            if match:
                findings.append(
                    {
                        "rule_id": "DOCKER-CURL-PIPE-SH-01",
                        "severity": "HIGH",
                        "confidence": 0.95,
                        "evidence": f"RUN {match.group(0)[:180]}",
                        "location": f"{clean_path}:{line_no}",
                        "explanation": (
                            "La instrucción `RUN` descarga un script remoto y lo canaliza directamente a un intérprete shell sin validar su integridad. "
                            "Corrección: 1) Descarga el artefacto en un archivo temporal con TLS estricto (`--proto '=https' --tlsv1.2 -fsSL`). "
                            "2) Verifica su hash SHA-256 (`sha256sum -c`) o firma GPG antes de ejecutarlo. "
                            "3) Elimina el instalador temporal en la misma capa `RUN`."
                        ),
                    }
                )

        elif instr == "ADD":
            has_checksum, sources = _extract_add_sources(args)
            remote_sources = [src for src in sources if _REMOTE_URL_TOKEN_RE.search(src)]
            if remote_sources and not has_checksum:
                findings.append(
                    {
                        "rule_id": "DOCKER-ADD-REMOTE-01",
                        "severity": "MEDIUM",
                        "confidence": 0.91,
                        "evidence": f"ADD {remote_sources[0][:180]}",
                        "location": f"{clean_path}:{line_no}",
                        "explanation": (
                            "Se utiliza `ADD` con una URL remota sin verificación criptográfica `--checksum=sha256:...`. "
                            "Corrección: 1) Añade `--checksum=sha256:<hash>` en BuildKit o sustituye `ADD` por `RUN curl ... && sha256sum -c`. "
                            "2) Usa `COPY` para archivos locales del contexto de compilación. "
                            "3) Evita incorporar artefactos remotos mutables durante el build."
                        ),
                    }
                )

        elif instr == "USER" and current_stage is not None:
            user_spec = args.split()[0].strip() if args.split() else ""
            current_stage["last_user"] = user_spec
            current_stage["last_user_line"] = line_no

    if stages:
        final_stage = stages[-1]
        final_image = str(final_stage.get("image") or "").strip().lower()
        last_user = final_stage.get("last_user")
        user_principal = str(last_user).split(":", 1)[0].strip().lower() if last_user else ""

        if user_principal in ("root", "0"):
            u_line = int(final_stage.get("last_user_line") or final_stage["from_line"])
            findings.append(
                {
                    "rule_id": "DOCKER-ROOT-USER-01",
                    "severity": "MEDIUM",
                    "confidence": 0.92,
                    "evidence": f"USER {last_user}",
                    "location": f"{clean_path}:{u_line}",
                    "explanation": (
                        "La etapa final del contenedor establece explícitamente el usuario `root` (UID 0). "
                        "Corrección: 1) Crea un usuario de sistema sin privilegios (`useradd --system --no-create-home`). "
                        "2) Ajusta permisos mínimos de lectura/ejecución sobre el directorio de la aplicación. "
                        "3) Declara `USER <usuario_no_root>` antes de `ENTRYPOINT` o `CMD`."
                    ),
                }
            )
        elif not user_principal and final_image and final_image != "scratch":
            f_line = int(final_stage["from_line"])
            findings.append(
                {
                    "rule_id": "DOCKER-ROOT-USER-01",
                    "severity": "MEDIUM",
                    "confidence": 0.85,
                    "evidence": f"Etapa final FROM {final_stage['image']} sin instrucción USER no privilegiada",
                    "location": f"{clean_path}:{f_line}",
                    "explanation": (
                        "La etapa final del Dockerfile no define una instrucción `USER` sin privilegios, por lo que el contenedor puede ejecutarse como `root` por defecto. "
                        "Corrección: 1) Crea o reutiliza un usuario no privilegiado (ej. UID >= 10000) en la etapa final. "
                        "2) Añade `USER <uid_no_root>` antes de `CMD`/`ENTRYPOINT`. "
                        "3) Verifica con `docker inspect` o `id -u` que el proceso principal no corra con UID 0."
                    ),
                }
            )

    return findings
