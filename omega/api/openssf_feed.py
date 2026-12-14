"""Adaptador del feed OpenSSF malicious-packages (formato OSV JSON, sin ejecución de código)."""

from __future__ import annotations

import json
import re
from typing import Any
import urllib.request

OSV_ID = re.compile(r"[A-Za-z][A-Za-z0-9]*(?:-[A-Za-z0-9]+){1,8}")


def parse_osv_malicious_package(advisory: dict[str, Any]) -> list[dict[str, Any]]:
    """Extrae entradas normalizadas de un advisory OSV (ej. MAL-2024-xxxx) para el catálogo CTI."""
    adv_id = str(advisory.get("id") or "").strip()
    if not adv_id:
        return []
    summary = str(advisory.get("summary") or advisory.get("details") or "")[:300]
    published = str(advisory.get("published") or "")
    records: list[dict[str, Any]] = []

    for affected in advisory.get("affected") or []:
        if not isinstance(affected, dict):
            continue
        pkg = affected.get("package") or {}
        ecosystem = str(pkg.get("ecosystem") or "").lower()
        name = str(pkg.get("name") or "").strip()
        if not name:
            continue
        records.append(
            {
                "advisory_id": adv_id,
                "ecosystem": ecosystem,
                "package_name": name,
                "summary": summary,
                "published": published,
                "source": "openssf-malicious-packages",
            }
        )
    return records


def build_advisory_index(advisories: list[dict[str, Any]]) -> dict[tuple[str, str], dict[str, Any]]:
    """Construye un índice en memoria (ecosystem, package_name) -> advisory para el scanner."""
    index: dict[tuple[str, str], dict[str, Any]] = {}
    for adv in advisories:
        for rec in parse_osv_malicious_package(adv):
            key = (rec["ecosystem"], rec["package_name"].lower())
            index[key] = {"id": rec["advisory_id"], "summary": rec["summary"], "source": rec["source"]}
    return index


def fetch_osv_package_advisories(
    ecosystem: str,
    package_name: str,
    *,
    version: str = "",
    timeout_seconds: float = 5.0,
) -> list[dict[str, Any]]:
    """Consulta metadatos OSV en solo lectura con timeout estricto y degradación elegante."""
    query = {"package": {"ecosystem": ecosystem, "name": package_name}}
    if version:
        query["version"] = version
    payload = json.dumps(query).encode("utf-8")
    req = urllib.request.Request(
        "https://api.osv.dev/v1/query",
        data=payload,
        method="POST",
        headers={
            "Content-Type": "application/json",
            "User-Agent": "OMEGA-Security-Platform/2.0.9",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout_seconds) as resp:
            limit = 2 * 1024 * 1024
            raw = resp.read(limit + 1)
            if len(raw) > limit:
                return []
            data = json.loads(raw)
            vulns = data.get("vulns") or []
            return [v for v in vulns if isinstance(v, dict) and str(v.get("id", "")).startswith("MAL-")]
    except Exception:
        return []


def fetch_osv_batch(
    targets: list[tuple[str, str, str]],
) -> tuple[list[list[str]], bool] | None:
    queries = [
        {"package": {"ecosystem": ecosystem, "name": name}, "version": version}
        for ecosystem, name, version in targets
    ]
    req = urllib.request.Request(
        "https://api.osv.dev/v1/querybatch",
        data=json.dumps({"queries": queries}).encode("utf-8"),
        headers={"Content-Type": "application/json", "User-Agent": "OMEGA-Security-Platform"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=5) as response:
            limit = 512 * 1024
            raw = response.read(limit + 1)
        if len(raw) > limit:
            return None
        response_data = json.loads(raw)
        results = response_data.get("results") if isinstance(response_data, dict) else None
        if not isinstance(results, list) or len(results) != len(targets):
            return None
        advisory_ids = []
        incomplete = False
        for result in results:
            if not isinstance(result, dict):
                return None
            vulns = result.get("vulns", [])
            if not isinstance(vulns, list):
                return None
            advisory_ids.append(sorted({
                item["id"] for item in vulns
                if isinstance(item, dict) and isinstance(item.get("id"), str)
                and len(item["id"]) <= 80 and OSV_ID.fullmatch(item["id"])
            }))
            incomplete = incomplete or bool(result.get("next_page_token"))
        return advisory_ids, incomplete
    except (OSError, ValueError):
        return None
