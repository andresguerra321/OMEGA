from __future__ import annotations

import io
import json
from pathlib import Path
import sys

_CLI_DIR = Path(__file__).resolve().parents[1]
if str(_CLI_DIR) not in sys.path:
    sys.path.insert(0, str(_CLI_DIR))

from dossier_verifier import compute_dossier_package_hash, verify_dossier_payload  # noqa: E402
import omega_cli  # noqa: E402


def _sample_dossier_v3() -> dict:
    genesis = "0" * 64
    h1 = "a" * 64
    h2 = "b" * 64
    payload = {
        "schemaVersion": "omega-dossier-v3",
        "exportedAtUtc": "2026-12-13T20:00:00Z",
        "caseMetadata": {
            "expedienteId": "11111111-1111-1111-1111-111111111111",
            "tenantId": "22222222-2222-2222-2222-222222222222",
            "title": "Expediente 11111111-1111-1111-1111-111111111111",
            "classification": "CONFIDENTIAL",
            "caseReference": "RAD-2026-001",
            "status": "OPEN",
            "clientName": "Cliente Uno",
            "counterpartyName": "Contraparte Dos",
            "courtName": "Juzgado 5 Civil",
            "processType": "CIVIL",
            "caseStage": "Pruebas",
        },
        "evidence": [
            {
                "documentId": "33333333-3333-3333-3333-333333333333",
                "sha256Hash": "c" * 64,
                "status": "INDEXED",
            }
        ],
        "activePermissions": [],
        "caseParties": [
            {"id": "44444444-4444-4444-4444-444444444444", "partyRole": "CLIENT", "displayName": "Cliente Uno", "primary": True}
        ],
        "conflictCertificates": [
            {"id": "55555555-5555-5555-5555-555555555555", "certificateSha256": "d" * 64}
        ],
        "chainOfCustody": {
            "status": "CHAIN_VALID",
            "genesisHash": genesis,
            "finalHash": h2,
            "entries": [
                {"chainSeq": 1, "previousHash": genesis, "currentHash": h1},
                {"chainSeq": 2, "previousHash": h1, "currentHash": h2},
            ],
        },
    }
    payload["packageIntegrity"] = {
        "algorithm": "SHA-256",
        "sha256Hash": compute_dossier_package_hash(payload),
    }
    return payload


def test_verify_dossier_cli_passes_valid_v3_and_fails_tampered(tmp_path: Path):
    dossier = _sample_dossier_v3()
    valid_path = tmp_path / "dossier_v3.json"
    valid_path.write_text(json.dumps(dossier), encoding="utf-8")

    out = io.StringIO()
    err = io.StringIO()
    code = omega_cli.main(["verify-dossier", str(valid_path), "--json"], stdout=out, stderr=err)
    assert code == omega_cli.EXIT_CLEAN
    parsed = json.loads(out.getvalue())
    assert parsed["valid"] is True
    assert parsed["packageHashValid"] is True
    assert parsed["chainValid"] is True
    assert "no sustituye valoración probatoria" in parsed["disclaimer"].lower()

    # Alterar un campo del expediente debe invalidar el hash del paquete -> código 1
    dossier["caseMetadata"]["caseStage"] = "Sentencia alterada"
    tampered_path = tmp_path / "dossier_tampered.json"
    tampered_path.write_text(json.dumps(dossier), encoding="utf-8")
    out2 = io.StringIO()
    code2 = omega_cli.main(["verify-dossier", str(tampered_path), "--json"], stdout=out2, stderr=io.StringIO())
    assert code2 == omega_cli.EXIT_FINDINGS
    parsed2 = json.loads(out2.getvalue())
    assert parsed2["valid"] is False
    assert parsed2["packageHashValid"] is False

    # Ruptura de cadena de custodia
    broken = _sample_dossier_v3()
    broken["chainOfCustody"]["entries"][1]["previousHash"] = "f" * 64
    res_broken = verify_dossier_payload(broken)
    assert res_broken["valid"] is False
    assert res_broken["chainValid"] is False
