"""Delta de dependencias en Pull Requests y verificación puntual de paquetes (`omega check`) — Fase D3.

Formatos de manifiestos y lockfiles soportados en RAM:
- npm: `package.json`, `package-lock.json`, `yarn.lock`, `pnpm-lock.yaml`
- pypi: `requirements*.txt`, `pyproject.toml`, `poetry.lock`
- cargo: `Cargo.toml`, `Cargo.lock`
- go: `go.mod`, `go.sum`
- maven: `pom.xml`
"""

from __future__ import annotations

from datetime import datetime, timezone
import re
import time
from typing import Any, Callable

from cicd_docker_scanner import YamlSafetyLimitError, safe_load_yaml_bounded
from openssf_feed import fetch_osv_batch, fetch_osv_package_advisories
from registry_clients import RegistryMetadataClient, validate_package_name
import repo_scanner
from schemas import ScanFinding

_SHARED_CHECK_CLIENT = RegistryMetadataClient(
    cache_ttl_seconds=300.0,
    timeout_seconds=5.0,
)

_ECOSYSTEM_ALIASES = {
    "npm": "npm",
    "node": "npm",
    "pypi": "pypi",
    "pip": "pypi",
    "python": "pypi",
    "maven": "maven",
    "mvn": "maven",
    "cargo": "cargo",
    "crates": "cargo",
    "rust": "cargo",
    "go": "go",
    "golang": "go",
}

_TOML_KV_RE = re.compile(r'^([A-Za-z0-9_.-]+)\s*=\s*["\']([^"\']+)["\']')
_REQ_SPLIT_RE = re.compile(r"([=<>!~]+)")
_YARN_HEADER_RE = re.compile(r'^"?(@?[^@\s",]+)@(?:npm:)?([^":,\s]+)')
_YARN_VERSION_RE = re.compile(r'^\s+version\s+"?([^"\s]+)"?')
_PNPM_KEY_RE = re.compile(r"^/?(@?[^@/\s]+(?:/[^@/\s]+)?)[@/]([0-9][^\s(:]*)")
_OSV_ECOSYSTEMS = {"npm": "npm", "pypi": "PyPI", "maven": "Maven", "cargo": "crates.io", "go": "Go"}
_EXACT_VERSION_RE = re.compile(r"[0-9v][A-Za-z0-9._+\-]{0,119}")
_JS_IMPORT = re.compile(r"(?:\bfrom\s*|\brequire\s*\(\s*|\bimport\s*(?:\(\s*)?)[\"']([@\w./-]+)[\"']")
_PY_IMPORT = re.compile(r"(?m)^\s*(?:from|import)\s+([A-Za-z_]\w*)")
_OTHER_PACKAGE_NAMES = {
    "maven": r"[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+",
    "cargo": r"[A-Za-z0-9_][A-Za-z0-9_-]*",
    "go": r"[A-Za-z0-9._~+-]+(?:/[A-Za-z0-9._~+-]+)*",
}


def _valid_coordinate(ecosystem: str, name: str) -> bool:
    if not name or len(name) > 255 or ".." in name or repo_scanner._redact_inline_secrets(name) != name:
        return False
    if ecosystem in ("npm", "pypi"):
        return validate_package_name(ecosystem, name) is not None
    return re.fullmatch(_OTHER_PACKAGE_NAMES.get(ecosystem, r"(?!)"), name) is not None


def _direct_imports(files: list[tuple[str, str]]) -> dict[str, set[str]]:
    found: dict[str, set[str]] = {"npm": set(), "pypi": set()}
    remaining = 512 * 1024
    for path, content in files:
        if path.endswith((".js", ".jsx", ".ts", ".tsx", ".mjs", ".cjs")):
            for item in _JS_IMPORT.findall(content[:remaining]):
                if not item.startswith("."):
                    parts = item.split("/")
                    found["npm"].add("/".join(parts[:2]) if item.startswith("@") else parts[0])
        elif path.endswith(".py"):
            found["pypi"].update(_PY_IMPORT.findall(content[:remaining]))
        else:
            continue
        remaining -= len(content[:remaining])
        if remaining == 0:
            break
    return found


def evaluate_known_vulnerabilities(
    dependencies: list[dict[str, Any]],
    files: list[tuple[str, str]],
    limitations: list[str],
) -> list[ScanFinding]:
    records = {}
    for dependency in dependencies:
        ecosystem = dependency.get("ecosystem", "")
        name = dependency.get("name", "")
        version = dependency.get("version", "")
        if ecosystem == "pypi":
            version = version.removeprefix("==")
        if (_valid_coordinate(ecosystem, name) and _EXACT_VERSION_RE.fullmatch(version)
                and repo_scanner._redact_inline_secrets(version) == version):
            records.setdefault((ecosystem, name, version), dependency.get("manifest_path") or "dependencias")
    if not records:
        return []
    targets = list(records)[:100]
    result = fetch_osv_batch([(_OSV_ECOSYSTEMS[eco], name, version) for eco, name, version in targets])
    if result is None:
        limitations.append("OSV no respondió con resultados utilizables para las versiones consultadas.")
        return []
    advisories, incomplete = result
    if incomplete or len(records) > len(targets):
        limitations.append("La consulta OSV cubrió una parte del inventario de dependencias.")
    imports = _direct_imports(files)
    findings = []
    for target, identifiers in zip(targets, advisories, strict=True):
        ecosystem, name, version = target
        known = [item for item in identifiers if not item.startswith("MAL-")]
        if not known:
            continue
        module = name.replace("-", "_").replace(".", "_") if ecosystem == "pypi" else name
        reach = ("Se encontró una importación directa aparente." if module in imports.get(ecosystem, set())
                 else "Alcance de uso pendiente de verificar.")
        evidence = ", ".join(known[:10])
        findings.append(ScanFinding(
            rule_id="PKG-KNOWN-VULNERABILITY-01", severity="MEDIUM", confidence=0.9,
            location=f"{repo_scanner._redact_inline_secrets(records[target])}:{name}@{version}"[:500],
            evidence=f"OSV: {evidence}",
            explanation=f"OSV asocia la versión con {evidence[:760]}. {reach}",
        ))
    return findings


def is_manifest_or_lockfile_path(rel_path: str) -> bool:
    base = rel_path.replace("\\", "/").rsplit("/", 1)[-1].lower()
    if base in (
        "package.json",
        "package-lock.json",
        "yarn.lock",
        "pnpm-lock.yaml",
        "pyproject.toml",
        "poetry.lock",
        "cargo.toml",
        "cargo.lock",
        "go.mod",
        "go.sum",
        "pom.xml",
    ):
        return True
    return base.startswith("requirements") and base.endswith(".txt")


def _clean_version(ver: str) -> str:
    return re.sub(r"^[~^=><!\s]+", "", (ver or "").strip())


def _build_purl(ecosystem: str, name: str, version: str = "") -> str:
    purl_eco = "golang" if ecosystem == "go" else ecosystem
    clean_ver = _clean_version(version)
    clean_name = name.strip()
    if ecosystem == "maven" and ":" in clean_name:
        clean_name = clean_name.replace(":", "/", 1)
    return f"pkg:{purl_eco}/{clean_name}" + (f"@{clean_ver}" if clean_ver else "")


def extract_additional_lockfile_dependencies(
    rel_path: str,
    text: str,
) -> tuple[list[tuple[str, str, str]], list[dict[str, Any]]]:
    """Extrae dependencias de lockfiles/manifiestos adicionales no cubiertos por el parser inicial."""
    clean_path = rel_path.replace("\\", "/")
    base = clean_path.rsplit("/", 1)[-1].lower()
    deps: list[tuple[str, str, str]] = []
    records: list[dict[str, Any]] = []

    def _add(eco: str, pkg: str, ver: str, line_no: int | None = None, *, direct: bool = False) -> None:
        p = pkg.strip()
        if not p:
            return
        loc = f"{clean_path}:{line_no}" if line_no else clean_path
        deps.append((eco, p, loc))
        records.append(
            {
                "ecosystem": eco,
                "name": p,
                "version": ver.strip(),
                "purl": _build_purl(eco, p, ver),
                "manifest_path": clean_path,
                "direct": direct,
            }
        )

    # 1. requirements-*.txt adicionales (requirements.txt base ya lo procesa repo_scanner)
    if base != "requirements.txt" and base.startswith("requirements") and base.endswith(".txt"):
        for idx, line in enumerate(text.splitlines(), start=1):
            cleaned = line.split("#", 1)[0].strip()
            if not cleaned or cleaned.startswith("-"):
                continue
            parts = _REQ_SPLIT_RE.split(cleaned, maxsplit=1)
            pkg_name = re.split(r"[\s\[\];]", parts[0], maxsplit=1)[0].strip()
            ver = "".join(parts[1:]).split(";", 1)[0].strip().removeprefix("==") if len(parts) > 1 else ""
            if pkg_name:
                _add("pypi", pkg_name, ver, idx, direct=True)

    # 2. yarn.lock (v1 y Berry v2+)
    elif base == "yarn.lock":
        current_pkg = ""
        current_line = 1
        for idx, raw_line in enumerate(text.splitlines(), start=1):
            if not raw_line.strip() or raw_line.lstrip().startswith("#"):
                continue
            if not raw_line.startswith((" ", "\t")) and raw_line.rstrip().endswith(":"):
                m = _YARN_HEADER_RE.match(raw_line.strip().rstrip(":"))
                current_pkg = m.group(1) if m else ""
                current_line = idx
            elif current_pkg:
                vm = _YARN_VERSION_RE.match(raw_line.replace(":", " ", 1))
                if vm:
                    _add("npm", current_pkg, vm.group(1), current_line, direct=False)
                    current_pkg = ""

    # 3. pnpm-lock.yaml
    elif base == "pnpm-lock.yaml":
        try:
            doc = safe_load_yaml_bounded(text)
        except (YamlSafetyLimitError, Exception):
            doc = None
        if isinstance(doc, dict):
            packages_block = doc.get("packages")
            if isinstance(packages_block, dict):
                for raw_key in packages_block.keys():
                    key_str = str(raw_key).strip()
                    m = _PNPM_KEY_RE.match(key_str)
                    if m:
                        _add("npm", m.group(1), m.group(2), direct=False)
            importers = doc.get("importers")
            if isinstance(importers, dict):
                for imp in importers.values():
                    if not isinstance(imp, dict):
                        continue
                    for sec in ("dependencies", "devDependencies", "optionalDependencies"):
                        sec_map = imp.get(sec)
                        if isinstance(sec_map, dict):
                            for pkg_name, pkg_val in sec_map.items():
                                ver = (
                                    str(pkg_val.get("version", ""))
                                    if isinstance(pkg_val, dict)
                                    else str(pkg_val or "")
                                )
                                ver = ver.split("(", 1)[0]
                                _add("npm", str(pkg_name), ver, direct=True)

    # 4. poetry.lock y Cargo.lock (bloques [[package]])
    elif base in ("poetry.lock", "cargo.lock"):
        eco = "pypi" if base == "poetry.lock" else "cargo"
        in_pkg = False
        cur_name = ""
        cur_ver = ""
        cur_line = 1
        for idx, raw_line in enumerate(text.splitlines(), start=1):
            stripped = raw_line.strip()
            if stripped == "[[package]]":
                if in_pkg and cur_name:
                    _add(eco, cur_name, cur_ver, cur_line, direct=False)
                in_pkg = True
                cur_name = ""
                cur_ver = ""
                cur_line = idx
                continue
            if stripped.startswith("[") and stripped != "[[package]]":
                if in_pkg and cur_name:
                    _add(eco, cur_name, cur_ver, cur_line, direct=False)
                in_pkg = False
                continue
            if in_pkg:
                m = _TOML_KV_RE.match(stripped)
                if m:
                    k, v = m.group(1), m.group(2)
                    if k == "name":
                        cur_name = v
                    elif k == "version":
                        cur_ver = v
        if in_pkg and cur_name:
            _add(eco, cur_name, cur_ver, cur_line, direct=False)

    # 5. pyproject.toml (PEP 621 y tool.poetry.dependencies)
    elif base == "pyproject.toml":
        section = ""
        in_pep621_deps = False
        for idx, raw_line in enumerate(text.splitlines(), start=1):
            stripped = raw_line.split("#", 1)[0].strip()
            if not stripped:
                continue
            if stripped.startswith("[") and stripped.endswith("]"):
                section = stripped[1:-1].strip().lower()
                in_pep621_deps = False
                continue
            if section == "project" and stripped.startswith("dependencies") and "[" in stripped:
                in_pep621_deps = True
                after_bracket = stripped.split("[", 1)[1]
                for item in re.findall(r'["\']([^"\']+)["\']', after_bracket):
                    parts = _REQ_SPLIT_RE.split(item, maxsplit=1)
                    pkg_name = re.split(r"[\s\[\];]", parts[0], maxsplit=1)[0].strip()
                    ver = "".join(parts[1:]).split(";", 1)[0].strip() if len(parts) > 1 else ""
                    if pkg_name:
                        _add("pypi", pkg_name, ver, idx, direct=True)
                if "]" in after_bracket:
                    in_pep621_deps = False
                continue
            if in_pep621_deps:
                for item in re.findall(r'["\']([^"\']+)["\']', stripped):
                    parts = _REQ_SPLIT_RE.split(item, maxsplit=1)
                    pkg_name = re.split(r"[\s\[\];]", parts[0], maxsplit=1)[0].strip()
                    ver = "".join(parts[1:]).split(";", 1)[0].strip() if len(parts) > 1 else ""
                    if pkg_name:
                        _add("pypi", pkg_name, ver, idx, direct=True)
                if "]" in stripped:
                    in_pep621_deps = False
                continue
            if section in ("tool.poetry.dependencies", "tool.poetry.group.dev.dependencies"):
                if "=" in stripped:
                    k, v = stripped.split("=", 1)
                    pkg_name = k.strip().strip("\"'")
                    if pkg_name.lower() == "python":
                        continue
                    vm = re.search(r'version\s*=\s*["\']([^"\']+)["\']', v) or re.search(
                        r'["\']([^"\']+)["\']', v
                    )
                    ver = vm.group(1) if vm else ""
                    _add("pypi", pkg_name, ver, idx, direct=True)

    # 6. go.sum
    elif base == "go.sum":
        seen_go: set[tuple[str, str]] = set()
        for idx, raw_line in enumerate(text.splitlines(), start=1):
            parts = raw_line.strip().split()
            if len(parts) < 2:
                continue
            mod = parts[0].strip()
            ver = parts[1].strip()
            if ver.endswith("/go.mod"):
                ver = ver[: -len("/go.mod")]
            key = (mod, ver)
            if mod and key not in seen_go:
                seen_go.add(key)
                _add("go", mod, ver, idx, direct=False)

    return deps, records


def _extract_dep_index_from_files(
    files: dict[str, str],
) -> dict[tuple[str, str], dict[str, dict[str, str]]]:
    index: dict[tuple[str, str], dict[str, dict[str, str]]] = {}
    for rel_path, text in sorted(files.items()):
        if not is_manifest_or_lockfile_path(rel_path):
            continue
        records: list[dict[str, Any]] = []
        repo_scanner._run_static_content_detectors(rel_path, text, [], [], records)
        for rec in records:
            eco = str(rec.get("ecosystem") or "").strip().lower()
            name = str(rec.get("name") or "").strip()
            if not _valid_coordinate(eco, name):
                continue
            ver = str(rec.get("version") or "").strip()
            if eco == "pypi":
                ver = ver.removeprefix("==")
            manifest = str(rec.get("manifest_path") or rel_path)
            normalized = re.sub(r"[-_.]+", "-", name.lower()) if eco == "pypi" else name
            key = (eco, normalized)
            index.setdefault(key, {}).setdefault(ver, {
                "ecosystem": eco,
                "name": name,
                "version": ver,
                "manifest_path": manifest,
            })
    return index


def _extract_files_for_delta(filename: str, raw: bytes) -> dict[str, str]:
    clean_base = filename.replace("\\", "/").rsplit("/", 1)[-1].strip()
    if is_manifest_or_lockfile_path(clean_base) and not raw.startswith((b"PK\x03\x04", b"\x1f\x8b")):
        if b"\x00" in raw[:1024]:
            raise ValueError("El manifiesto contiene bytes binarios no permitidos.")
        return {clean_base: raw.decode("utf-8-sig", errors="replace")}
    repo_scanner.validate_archive(filename, raw)
    files = repo_scanner._extract_text_files_in_memory(filename, raw, max_files=repo_scanner.DEFAULT_MAX_FILES + 1)
    if len(files) > repo_scanner.DEFAULT_MAX_FILES:
        raise ValueError("El snapshot supera el máximo de archivos para comparar.")
    roots = {path.split("/", 1)[0] for path, _ in files}
    if len(roots) == 1 and all("/" in path for path, _ in files):
        root = next(iter(roots))
        if re.fullmatch(r".+-[0-9a-f]{7,40}", root):
            return {path.split("/", 1)[1]: text for path, text in files}
    return dict(files)


def evaluate_pkg_rules_on_dependencies(
    targets: list[dict[str, str]],
    *,
    offline: bool = False,
    registry_client: RegistryMetadataClient | None = None,
    advisory_lookup: Callable[[str, str], dict[str, Any] | None] | None = None,
    now: datetime | None = None,
    limitations: list[str] | None = None,
) -> list[ScanFinding]:
    """Ejecuta las reglas PKG-* sobre una lista de dependencias nuevas o actualizadas."""
    findings: list[ScanFinding] = []
    ref_now = now or datetime.now(timezone.utc)
    client = None if offline else (registry_client or _SHARED_CHECK_CLIENT)
    deadline = time.monotonic() + 20.0
    seen: set[tuple[str, str, str]] = set()
    resolved = {
        (item.get("ecosystem"), item.get("name"))
        for item in targets if _EXACT_VERSION_RE.fullmatch(item.get("version") or "")
    }

    for item in targets:
        eco = str(item.get("ecosystem") or "").strip().lower()
        pkg_name = str(item.get("name") or "").strip()
        ver = str(item.get("version") or "").strip()
        manifest = str(item.get("manifest_path") or f"{eco}:{pkg_name}")
        if not _valid_coordinate(eco, pkg_name):
            continue
        key = (eco, pkg_name, ver)
        if key in seen:
            continue
        seen.add(key)

        exact_version = ver if _EXACT_VERSION_RE.fullmatch(ver) and repo_scanner._redact_inline_secrets(ver) == ver else ""
        loc = f"{manifest}:{pkg_name}" + (f"@{exact_version}" if exact_version else "")
        repo_scanner._check_typosquatting(eco, pkg_name, loc, findings)

        adv = None
        lookup_version = not ver or bool(exact_version)
        if not lookup_version and (eco, pkg_name) not in resolved and not offline and limitations is not None:
            notice = "Algunas dependencias requieren una versión resuelta para consultar avisos y metadatos."
            if notice not in limitations:
                limitations.append(notice)
        lookup_available = lookup_version and time.monotonic() + 5 <= deadline
        if advisory_lookup is not None:
            adv = advisory_lookup(eco, pkg_name)
        elif not offline and lookup_available:
            adv = next(iter(fetch_osv_package_advisories(
                _OSV_ECOSYSTEMS[eco], pkg_name, version=exact_version,
            )), None)
        if adv:
            findings.append(
                ScanFinding(
                    rule_id="PKG-MALICIOUS-ADVISORY-01",
                    severity="CRITICAL",
                    confidence=0.98,
                    evidence="Coincidencia en el catálogo de paquetes maliciosos.",
                    location=loc[:500],
                    explanation="El paquete coincide con un aviso de paquete malicioso.",
                )
            )

        if client is not None and lookup_version and eco in ("npm", "pypi") and time.monotonic() + 5 <= deadline:
            meta = client.get_package_metadata(eco, pkg_name, exact_version)
            if meta is not None:
                repo_scanner._run_metadata_context_detectors(meta, loc[:500], findings, ref_now)
                if meta.suspicious_install_script:
                    findings.append(ScanFinding(
                        rule_id="NPM-POSTINSTALL-EXEC-01", severity="HIGH", confidence=0.92,
                        evidence="Script de instalación sospechoso declarado en el registro npm.",
                        location=loc[:500],
                        explanation="El script de instalación declara un patrón de ejecución sospechoso.",
                    ))
        if not offline and time.monotonic() + 5 > deadline and limitations is not None:
            notice = "Se alcanzó el límite de tiempo para consultas externas."
            if notice not in limitations:
                limitations.append(notice)

    return findings


def compute_archive_dependency_delta(
    base_filename: str,
    base_bytes: bytes,
    head_filename: str,
    head_bytes: bytes,
    *,
    offline: bool = False,
    include_known_vulnerabilities: bool = False,
    registry_client: RegistryMetadataClient | None = None,
    advisory_lookup: Callable[[str, str], dict[str, Any] | None] | None = None,
    now: datetime | None = None,
) -> dict[str, Any]:
    """Calcula dependencias añadidas, actualizadas y eliminadas entre base y head y evalúa PKG-*."""
    if len(base_bytes) > repo_scanner.DEFAULT_MAX_BYTES or len(head_bytes) > repo_scanner.DEFAULT_MAX_BYTES:
        raise ValueError("Uno de los snapshots supera el límite máximo permitido en RAM.")

    base_files = _extract_files_for_delta(base_filename, base_bytes)
    head_files = _extract_files_for_delta(head_filename, head_bytes)
    base_index = _extract_dep_index_from_files(base_files)
    head_index = _extract_dep_index_from_files(head_files)

    added: list[dict[str, str]] = []
    updated: list[dict[str, str]] = []
    removed: list[dict[str, str]] = []

    for key in sorted(base_index.keys() | head_index.keys()):
        before = base_index.get(key, {})
        after = head_index.get(key, {})
        previous = sorted(before.keys() - after.keys())
        current = sorted(after.keys() - before.keys())
        if len(previous) == len(current) == 1:
            updated.append({**after[current[0]], "previous_version": previous[0]})
            continue
        added.extend(after[version] for version in current)
        for version in previous:
            item = before[version].copy()
            item["previous_version"] = item.pop("version")
            removed.append(item)

    changed_targets = [*added, *updated]
    limitations: list[str] = []
    findings = evaluate_pkg_rules_on_dependencies(
        changed_targets,
        offline=offline,
        registry_client=registry_client,
        advisory_lookup=advisory_lookup,
        now=now,
        limitations=limitations,
    )
    if include_known_vulnerabilities and not offline:
        findings.extend(evaluate_known_vulnerabilities(changed_targets, list(head_files.items()), limitations))
    for path, content in head_files.items():
        old_content = base_files.get(path)
        if content == old_content:
            continue
        current_findings: list[ScanFinding] = []
        previous_findings: list[ScanFinding] = []
        repo_scanner._run_static_content_detectors(path, content, current_findings, [])
        if old_content is not None:
            repo_scanner._run_static_content_detectors(path, old_content, previous_findings, [])
        previous_keys = {(f.rule_id, f.location, f.evidence) for f in previous_findings}
        findings.extend(
            f.model_copy(update={"evidence": ""})
            for f in current_findings if (f.rule_id, f.location, f.evidence) not in previous_keys
        )
    findings = [repo_scanner._redact_finding(finding) for finding in findings]
    score, breakdown = repo_scanner.compute_explainable_score(findings)
    summary = (
        f"Se detectaron {len(findings)} señal(es) en dependencias modificadas con puntaje {score}/100."
        if findings
        else "Sin señales detectadas con las reglas actuales."
    )

    for entry in (*added, *updated, *removed):
        for key in ("manifest_path", "version", "previous_version"):
            if key in entry:
                entry[key] = repo_scanner._redact_inline_secrets(entry[key])

    return {
        "added": added,
        "updated": updated,
        "removed": removed,
        "counts": {
            "added": len(added),
            "updated": len(updated),
            "removed": len(removed),
        },
        "findings": [f.model_dump() for f in findings],
        "limitations": limitations,
        "score": score,
        "score_breakdown": breakdown,
        "summary": summary,
    }


def parse_package_spec(spec: str) -> tuple[str, str, str]:
    """Parsea `<ecosistema>:<paquete>[@<versión>]` soportando paquetes scoped npm (`npm:@scope/pkg@1.2.3`)."""
    raw = (spec or "").strip()
    if ":" not in raw:
        raise ValueError(
            "Formato inválido. Usa <ecosistema>:<paquete>@<versión> (ej. npm:lodash@4.17.21 o pypi:requests@2.32.3)."
        )
    eco_raw, rest = raw.split(":", 1)
    eco = _ECOSYSTEM_ALIASES.get(eco_raw.strip().lower(), "")
    if not eco:
        raise ValueError(
            f"Ecosistema '{eco_raw}' no soportado. Usa uno de: npm, pypi, maven, cargo, go."
        )
    rest = rest.strip()
    if not rest or any(ord(ch) < 0x20 or ord(ch) == 0x7F for ch in rest):
        raise ValueError("Nombre de paquete vacío o con caracteres de control no permitidos.")

    if rest.startswith("@"):
        # Scoped npm package: @scope/pkg o @scope/pkg@1.2.3
        slash_idx = rest.find("/")
        if slash_idx <= 1:
            raise ValueError("Paquete scoped inválido; se esperaba @scope/nombre[@versión].")
        at_ver = rest.find("@", slash_idx + 1)
        if at_ver == -1:
            pkg_name, version = rest, ""
        else:
            pkg_name, version = rest[:at_ver], rest[at_ver + 1 :]
    elif "==" in rest:
        pkg_name, version = rest.split("==", 1)
    elif "@" in rest:
        pkg_name, version = rest.rsplit("@", 1)
    else:
        pkg_name, version = rest, ""

    pkg_name = pkg_name.strip()
    version = version.strip()
    if not _valid_coordinate(eco, pkg_name):
        raise ValueError("Nombre de paquete inválido.")
    if version and (not _EXACT_VERSION_RE.fullmatch(version) or repo_scanner._redact_inline_secrets(version) != version):
        raise ValueError("Usa una versión exacta del paquete.")
    return eco, pkg_name, version


def check_package_spec(
    spec: str,
    *,
    offline: bool = False,
    registry_client: RegistryMetadataClient | None = None,
    advisory_lookup: Callable[[str, str], dict[str, Any] | None] | None = None,
    now: datetime | None = None,
) -> dict[str, Any]:
    """Verifica un paquete puntual con reglas PKG-*, caché TTL 300 s y timeout 5 s."""
    eco, pkg_name, version = parse_package_spec(spec)
    target = {
        "ecosystem": eco,
        "name": pkg_name,
        "version": version,
        "manifest_path": "omega-check",
    }
    limitations: list[str] = []
    findings = evaluate_pkg_rules_on_dependencies(
        [target],
        offline=offline,
        registry_client=registry_client,
        advisory_lookup=advisory_lookup,
        now=now,
        limitations=limitations,
    )
    if not offline:
        findings.extend(evaluate_known_vulnerabilities([target], [], limitations))
    metadata = None
    if not offline and eco in ("npm", "pypi"):
        registry = registry_client or _SHARED_CHECK_CLIENT
        metadata = registry.get_package_metadata(eco, pkg_name, version)
    findings = [repo_scanner._redact_finding(finding) for finding in findings]
    score, breakdown = repo_scanner.compute_explainable_score(findings)
    if offline:
        limitations.append(
            "Modo --offline: solo verificación estática local; sin consultas a registries externos."
        )
    elif eco not in ("npm", "pypi"):
        limitations.append(
            f"Metadatos de registro disponibles para npm y PyPI. Para {eco} se consultan avisos OSV."
        )

    summary = (
        f"Se detectaron {len(findings)} señal(es) para {eco}:{pkg_name}"
        + (f"@{version}" if version else "")
        + f" (puntaje {score}/100)."
        if findings
        else "Sin señales detectadas con las reglas actuales."
    )
    return {
        "ecosystem": eco,
        "name": pkg_name,
        "version": version,
        "purl": _build_purl(eco, pkg_name, version),
        "offline": offline,
        "registry": (
            {
                "version": metadata.release_version,
                "declared_license": (repo_scanner._redact_inline_secrets(metadata.declared_license)
                                     if metadata.declared_license else None),
                "attestations_declared": metadata.attestations_declared,
            } if metadata is not None and (not version or metadata.release_version == version) else None
        ),
        "score": score,
        "score_breakdown": breakdown,
        "findings": [f.model_dump() for f in findings],
        "limitations": limitations,
        "summary": summary,
        "zero_retention_notice": "Verificación puntual de metadatos en RAM; cero ejecución de código.",
    }
