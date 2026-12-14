"""Verificador offline de integridad técnica para dossiers JSON de OMEGA (`omega verify-dossier`)."""

from __future__ import annotations

import hashlib
import json
from pathlib import Path
from typing import Any

DISCLAIMER = (
    "Verificación técnica offline de integridad SHA-256; sin señales de alteración en el paquete "
    "no sustituye valoración probatoria jurisdiccional ni constituye firma electrónica."
)


def _update_frame(md: "hashlib._Hash", value: Any) -> None:
    if value is None:
        md.update(b"-1;")
        return
    raw = str(value).encode("utf-8")
    md.update(f"{len(raw)}:".encode("ascii"))
    md.update(raw)
    md.update(b";")


def compute_dossier_package_hash(payload: dict[str, Any]) -> str:
    """Replica de forma bit-exacta ForensicDossierExportService.computePackageHash (v2 y v3)."""
    meta = payload.get("caseMetadata") or {}
    evidence = list(payload.get("evidence") or [])
    permissions = list(payload.get("activePermissions") or [])
    case_parties = list(payload.get("caseParties") or [])
    conflict_certs = list(payload.get("conflictCertificates") or [])
    chain = payload.get("chainOfCustody") or {}
    exported_at = payload.get("exportedAtUtc")
    schema = str(payload.get("schemaVersion") or "")

    md = hashlib.sha256()
    _update_frame(md, meta.get("expedienteId"))
    _update_frame(md, meta.get("tenantId"))
    _update_frame(md, meta.get("title"))
    _update_frame(md, meta.get("classification"))
    _update_frame(md, exported_at)
    _update_frame(md, meta.get("caseReference"))
    _update_frame(md, meta.get("status"))
    _update_frame(md, meta.get("clientName"))
    _update_frame(md, meta.get("counterpartyName"))
    _update_frame(md, meta.get("courtName"))
    _update_frame(md, meta.get("processType"))
    _update_frame(md, meta.get("caseStage"))

    _update_frame(md, str(len(evidence)))
    for item in evidence:
        _update_frame(md, item.get("documentId"))
        _update_frame(md, item.get("sha256Hash"))
        _update_frame(md, item.get("status"))

    _update_frame(md, str(len(permissions)))
    for perm in permissions:
        _update_frame(md, perm.get("userId"))
        _update_frame(md, perm.get("permission"))

    if schema == "omega-dossier-v3" or "caseParties" in payload or "conflictCertificates" in payload:
        _update_frame(md, str(len(case_parties)))
        for party in case_parties:
            _update_frame(md, party.get("id"))
            _update_frame(md, party.get("partyRole"))
            _update_frame(md, party.get("displayName"))

        _update_frame(md, str(len(conflict_certs)))
        for cert in conflict_certs:
            _update_frame(md, cert.get("id"))
            _update_frame(md, cert.get("certificateSha256"))

    _update_frame(md, chain.get("finalHash"))
    return md.hexdigest()


def verify_dossier_payload(payload: dict[str, Any]) -> dict[str, Any]:
    """Verifica el hash del paquete y la continuidad de la cadena de custodia de un dossier JSON."""
    if not isinstance(payload, dict):
        raise ValueError("El dossier JSON debe ser un objeto válido.")

    schema = str(payload.get("schemaVersion") or "")
    integrity = payload.get("packageIntegrity") or {}
    declared_hash = str(integrity.get("sha256Hash") or "").strip().lower()
    computed_hash = compute_dossier_package_hash(payload).lower()
    package_hash_ok = bool(declared_hash) and declared_hash == computed_hash

    chain = payload.get("chainOfCustody") or {}
    entries = list(chain.get("entries") or [])
    genesis = str(chain.get("genesisHash") or "")
    declared_final = str(chain.get("finalHash") or "")

    chain_ok = True
    chain_issues: list[str] = []
    expected_prev = genesis
    for idx, entry in enumerate(entries):
        prev_h = str(entry.get("previousHash") or "")
        curr_h = str(entry.get("currentHash") or "")
        if expected_prev and prev_h != expected_prev:
            chain_ok = False
            chain_issues.append(f"Discontinuidad en entrada #{idx + 1} (previousHash no coincide).")
        if not curr_h:
            chain_ok = False
            chain_issues.append(f"Entrada #{idx + 1} sin currentHash.")
        expected_prev = curr_h

    if entries and declared_final and expected_prev != declared_final:
        chain_ok = False
        chain_issues.append("El finalHash declarado no coincide con la última entrada de la cadena.")

    if str(chain.get("status") or "").upper() == "CHAIN_COMPROMISED":
        chain_ok = False
        chain_issues.append("El dossier exportado ya marcaba la cadena como CHAIN_COMPROMISED.")

    valid = package_hash_ok and chain_ok
    return {
        "valid": valid,
        "schemaVersion": schema or "unknown",
        "packageHashValid": package_hash_ok,
        "declaredPackageSha256": declared_hash,
        "computedPackageSha256": computed_hash,
        "chainValid": chain_ok,
        "entriesChecked": len(entries),
        "issues": ([] if package_hash_ok else ["El hash SHA-256 del paquete no coincide con el contenido del dossier."])
        + chain_issues,
        "disclaimer": DISCLAIMER,
    }


def verify_dossier_file(path: Path) -> dict[str, Any]:
    raw = path.read_text(encoding="utf-8")
    payload = json.loads(raw)
    return verify_dossier_payload(payload)
