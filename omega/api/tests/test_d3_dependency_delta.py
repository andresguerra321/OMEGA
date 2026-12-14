from __future__ import annotations

import io
import json
import tarfile

import pytest

from dependency_delta import (
    check_package_spec,
    compute_archive_dependency_delta,
    extract_additional_lockfile_dependencies,
    parse_package_spec,
)
from repo_scanner import scan_archive_bytes
from registry_clients import RegistryMetadataClient


def test_known_osv_signals_keep_advisory_ids_and_context(monkeypatch):
    import dependency_delta

    def batch(targets):
        assert targets == [("npm", "fixture-lib", "1.2.3")]
        return [["GHSA-fixture-2026-0001", "MAL-2026-10"]], False

    monkeypatch.setattr(dependency_delta, "fetch_osv_batch", batch)
    notes = []
    findings = dependency_delta.evaluate_known_vulnerabilities(
        [{"ecosystem": "npm", "name": "fixture-lib", "version": "1.2.3", "manifest_path": "package-lock.json"}],
        [("app.js", 'import item from "fixture-lib/subpath";')], notes,
    )
    assert notes == []
    assert findings[0].rule_id == "PKG-KNOWN-VULNERABILITY-01"
    assert "importación directa aparente" in findings[0].explanation
    assert "MAL-" not in findings[0].evidence


def test_delta_redacts_credentials_in_dependency_versions():
    fixture = "sk_live_" + "Ab8F54Gj37pQ2Fn7L52D6"
    before = _tar({"package.json": _pkg({"fixture-lib": "1.2.3"})})
    after = _tar({"package.json": _pkg({"fixture-lib": fixture})})
    delta = compute_archive_dependency_delta("before.tar.gz", before, "after.tar.gz", after, offline=True)
    assert delta["updated"][0]["version"] == "[CREDENTIAL_REDACTED]"
    assert fixture not in json.dumps(delta)


def _tar(entries: dict[str, bytes]) -> bytes:
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:gz") as tf:
        for name, data in entries.items():
            info = tarfile.TarInfo(name=name)
            info.size = len(data)
            tf.addfile(info, io.BytesIO(data))
    return buf.getvalue()


def _pkg(deps: dict[str, str]) -> bytes:
    return json.dumps({"name": "demo", "dependencies": deps}).encode("utf-8")


def test_delta_reports_added_updated_removed_and_evaluates_only_changed_packages():
    base = _tar({"package.json": _pkg({"express": "4.19.2", "lodash": "4.17.20", "chalk": "5.3.0"})})
    head = _tar({"package.json": _pkg({"express": "4.19.2", "lodash": "4.17.21", "expres": "1.0.0"})})

    evaluated: list[str] = []

    def lookup(eco: str, pkg: str):
        evaluated.append(pkg)
        return {"id": "MAL-2026-0042"} if pkg == "expres" else None

    delta = compute_archive_dependency_delta(
        "base.tar.gz", base, "head.tar.gz", head, offline=True, advisory_lookup=lookup
    )
    assert delta["counts"] == {"added": 1, "updated": 1, "removed": 1}
    assert delta["added"][0]["name"] == "expres"
    assert delta["updated"][0]["previous_version"] == "4.17.20"
    assert delta["removed"][0]["name"] == "chalk"
    # Solo lo nuevo o cambiado se evalúa: express (sin cambios) nunca se consulta
    assert sorted(evaluated) == ["expres", "lodash"]
    rules = {f["rule_id"] for f in delta["findings"]}
    assert {"PKG-TYPOSQUAT-01", "PKG-MALICIOUS-ADVISORY-01"} <= rules
    assert delta["score"] > 0


def test_pr_without_lockfile_changes_produces_no_noise():
    snapshot = _tar({"package.json": _pkg({"react": "19.0.0"}), "src/app.js": b"console.log(1)\n"})
    delta = compute_archive_dependency_delta("b.tar.gz", snapshot, "h.tar.gz", snapshot, offline=True)
    assert delta["counts"] == {"added": 0, "updated": 0, "removed": 0}
    assert delta["findings"] == []
    assert "sin señales detectadas con las reglas actuales" in delta["summary"].lower()


def test_pr_detects_changed_resolved_version_and_sanitizes_install_metadata(monkeypatch):
    import dependency_delta

    def snapshot(sha: str, version: str) -> bytes:
        lock = {"packages": {
            "node_modules/example-widget": {"version": version},
            "node_modules/other/node_modules/example-widget": {"version": "1.0.0"},
        }}
        return _tar({
            f"acme-demo-{sha}/package.json": _pkg({"example-widget": "^1.0.0"}),
            f"acme-demo-{sha}/package-lock.json": json.dumps(lock).encode(),
        })

    queries = []

    def registry(url, timeout):
        assert timeout == 5.0
        return {"dist-tags": {"latest": "2.0.0"}, "versions": {
            "1.2.4": {"scripts": {"postinstall": "eval(proprietary_test_secret)"}},
            "2.0.0": {},
        }}

    def osv(eco, pkg, *, version):
        queries.append((eco, pkg, version))
        return []

    monkeypatch.setattr(dependency_delta, "fetch_osv_package_advisories", osv)
    delta = compute_archive_dependency_delta(
        "base.tar.gz", snapshot("aaaaaaa", "1.2.3"), "head.tar.gz", snapshot("bbbbbbb", "1.2.4"),
        registry_client=RegistryMetadataClient(fetcher=registry),
    )
    assert delta["counts"] == {"added": 0, "updated": 1, "removed": 0}
    assert delta["updated"][0]["manifest_path"] == "package-lock.json"
    assert queries == [("npm", "example-widget", "1.2.4")]
    assert [f["rule_id"] for f in delta["findings"]] == ["NPM-POSTINSTALL-EXEC-01"]
    assert "proprietary_test_secret" not in json.dumps(delta)


def test_multipart_delta_route_requires_internal_auth_and_compares_both_snapshots(monkeypatch):
    from fastapi.testclient import TestClient
    from main import app

    monkeypatch.setenv("INTERNAL_SERVICE_TOKEN", "test-token")
    monkeypatch.setenv("OMEGA_REQUIRE_HMAC", "false")
    client = TestClient(app)
    snapshots = {
        "base_file": ("base.tar.gz", _tar({"package.json": _pkg({"lodash": "4.17.20"})})),
        "head_file": ("head.tar.gz", _tar({"package.json": _pkg({"lodash": "4.17.21"})})),
    }
    assert client.post("/api/repo/pr-delta", files=snapshots).status_code == 401
    response = client.post(
        "/api/repo/pr-delta", files=snapshots, data={"offline": "true"},
        headers={"X-Internal-Service-Token": "test-token"},
    )
    assert response.status_code == 200, response.text
    assert response.json()["updated"][0]["version"] == "4.17.21"


def test_additional_lockfile_parsers_cover_yarn_pnpm_poetry_cargo_go_sum_and_requirements_variants():
    yarn = '# yarn lockfile v1\n\nlodash@^4.17.21:\n  version "4.17.21"\n  resolved "x"\n'
    pnpm = "lockfileVersion: '9.0'\npackages:\n  /axios@1.7.9:\n    resolution: {integrity: x}\n"
    poetry = '[[package]]\nname = "requests"\nversion = "2.32.3"\n\n[[package]]\nname = "idna"\nversion = "3.10"\n'
    cargo = '[[package]]\nname = "serde"\nversion = "1.0.210"\n'
    gosum = "github.com/pkg/errors v0.9.1 h1:abc=\ngithub.com/pkg/errors v0.9.1/go.mod h1:def=\n"
    reqdev = "pytest==8.3.4\n"

    def names(path: str, text: str) -> set[tuple[str, str, str]]:
        _, recs = extract_additional_lockfile_dependencies(path, text)
        return {(r["ecosystem"], r["name"], r["version"]) for r in recs}

    assert ("npm", "lodash", "4.17.21") in names("yarn.lock", yarn)
    assert ("npm", "axios", "1.7.9") in names("pnpm-lock.yaml", pnpm)
    assert {("pypi", "requests", "2.32.3"), ("pypi", "idna", "3.10")} <= names("poetry.lock", poetry)
    assert ("cargo", "serde", "1.0.210") in names("Cargo.lock", cargo)
    assert names("go.sum", gosum) == {("go", "github.com/pkg/errors", "v0.9.1")}
    assert ("pypi", "pytest", "8.3.4") in names("requirements-dev.txt", reqdev)

    # Integrado al scanner completo: aparecen en el SBOM
    res = scan_archive_bytes("lock.tar.gz", _tar({"poetry.lock": poetry.encode()}))
    assert any(d["name"] == "requests" for d in res.dependencies)


def test_parse_package_spec_and_check_offline_including_scoped_and_hostile_inputs():
    assert parse_package_spec("npm:@scope/pkg@1.2.3") == ("npm", "@scope/pkg", "1.2.3")
    assert parse_package_spec("pypi:requests==2.32.3") == ("pypi", "requests", "2.32.3")
    assert parse_package_spec("node:lodash") == ("npm", "lodash", "")
    for bad in ("lodash@1.0.0", "ruby:rails@7", "npm:../../etc", "npm:\x07evil"):
        with pytest.raises(ValueError):
            parse_package_spec(bad)

    clean = check_package_spec("npm:lodash@4.17.21", offline=True)
    assert clean["findings"] == []
    assert clean["purl"] == "pkg:npm/lodash@4.17.21"
    assert any("--offline" in lim for lim in clean["limitations"])

    risky = check_package_spec("npm:lodahs@1.0.0", offline=True)
    assert any(f["rule_id"] == "PKG-TYPOSQUAT-01" for f in risky["findings"])
    assert "seguro" not in json.dumps(risky, ensure_ascii=False).lower()
