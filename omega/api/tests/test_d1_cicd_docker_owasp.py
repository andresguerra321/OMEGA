from __future__ import annotations

import io
import json
from pathlib import Path
import tarfile

from repo_scanner import load_scanner_weights, scan_archive_bytes
from sarif_exporter import scan_status_to_sarif, validate_sarif_document


def _build_tar_gz(entries: dict[str, bytes]) -> bytes:
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:gz") as tf:
        for name, data in entries.items():
            info = tarfile.TarInfo(name=name)
            info.size = len(data)
            tf.addfile(info, io.BytesIO(data))
    return buf.getvalue()


def test_gha_rules_detect_unpinned_prt_checkout_expr_injection_and_broad_permissions():
    vulnerable_workflow = """name: Insecure PR Target
on:
  pull_request_target:
    types: [opened, synchronize]

permissions: write-all

jobs:
  pr-build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with:
          ref: ${{ github.event.pull_request.head.sha }}
      - name: Unsafe echo
        run: |
          echo "PR title: ${{ github.event.pull_request.title }}"
"""
    raw = _build_tar_gz({".github/workflows/insecure.yml": vulnerable_workflow.encode("utf-8")})
    res = scan_archive_bytes("repo.tar.gz", raw)
    rule_ids = {f.rule_id for f in res.findings}

    assert "GHA-UNPINNED-ACTION-01" in rule_ids
    assert "GHA-PRT-CHECKOUT-01" in rule_ids
    assert "GHA-EXPR-INJECTION-01" in rule_ids
    assert "GHA-PERMS-BROAD-01" in rule_ids

    sarif_doc = scan_status_to_sarif(res)
    validate_sarif_document(sarif_doc)
    sarif_rules = {r["id"]: r for r in sarif_doc["runs"][0]["tool"]["driver"]["rules"]}
    assert "ci-cd" in sarif_rules["GHA-PRT-CHECKOUT-01"]["properties"]["tags"]
    assert "external/cwe/cwe-78" in sarif_rules["GHA-EXPR-INJECTION-01"]["properties"]["tags"]


def test_gha_clean_pinned_workflow_and_env_mitigation_produce_zero_false_positives():
    clean_workflow = """name: Hardened CI
on:
  pull_request:
    branches: [main]

permissions:
  contents: read

jobs:
  verify:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1
      - uses: ./.github/actions/local-helper
      - uses: docker://alpine@sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
      - name: Safe env handling
        env:
          PR_TITLE: ${{ github.event.pull_request.title }}
        run: |
          printf '%s\\n' "$PR_TITLE"
"""
    raw = _build_tar_gz({".github/workflows/clean.yml": clean_workflow.encode("utf-8")})
    res = scan_archive_bytes("clean-ci.tar.gz", raw)
    assert res.findings == []
    assert res.score == 0
    assert "sin señales detectadas con las reglas actuales" in res.summary.lower()


def test_yaml_billion_laughs_and_deep_nesting_bombs_fail_safely_without_crashing():
    billion_laughs = """a: &a ["lol","lol","lol","lol","lol"]
b: &b [*a,*a,*a,*a,*a]
c: &c [*b,*b,*b,*b,*b]
d: &d [*c,*c,*c,*c,*c]
on: push
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - run: echo ok
"""
    deep_yaml = "on: push\njobs:\n" + "".join(f"{'  ' * i}k{i}:\n" for i in range(1, 45)) + f"{'  ' * 45}val: 1\n"

    raw = _build_tar_gz(
        {
            ".github/workflows/bomb.yml": billion_laughs.encode("utf-8"),
            ".github/workflows/deep.yaml": deep_yaml.encode("utf-8"),
        }
    )
    res = scan_archive_bytes("hostile-yaml.tar.gz", raw)
    assert res.status == "COMPLETED"
    assert len(res.limitations) >= 2
    assert any("bomba de alias" in lim.lower() or "anclas yaml" in lim.lower() for lim in res.limitations)
    assert any("profundidad máxima" in lim.lower() for lim in res.limitations)


def test_dockerfile_rules_detect_all_four_risks_and_allow_clean_multistage_builds():
    insecure_dockerfile = """FROM ubuntu:latest
ADD https://downloads.example.invalid/agent.tar.gz /opt/agent.tar.gz
RUN curl -fsSL https://get.example.invalid/install.sh | bash
USER root
CMD ["/opt/agent"]
"""
    res_bad = scan_archive_bytes("Dockerfile", insecure_dockerfile.encode("utf-8"))
    bad_rules = {f.rule_id for f in res_bad.findings}
    assert bad_rules == {
        "DOCKER-LATEST-TAG-01",
        "DOCKER-ADD-REMOTE-01",
        "DOCKER-CURL-PIPE-SH-01",
        "DOCKER-ROOT-USER-01",
    }

    clean_multistage = """FROM golang:1.23.4-alpine AS builder
WORKDIR /src
COPY . .
RUN go build -o /out/app ./cmd/app

FROM alpine:3.20.3
ADD --checksum=sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef https://trust.example/ca.pem /etc/ssl/certs/ca.pem
COPY --from=builder /out/app /usr/local/bin/app
RUN adduser -D -u 10001 appuser
USER appuser
ENTRYPOINT ["/usr/local/bin/app"]
"""
    res_clean = scan_archive_bytes("Dockerfile", clean_multistage.encode("utf-8"))
    assert res_clean.findings == []
    assert res_clean.score == 0


def test_static_owasp_top10_rules_detect_vulnerable_code_and_redact_inline_secrets():
    synthetic_gh = "ghp_" + ("B8c9D1e2F3g4H5j6K7m8N9p0Q1r2S3t4U5v6")
    vulnerable_py = f"""import hashlib
import os
import pickle
import subprocess
import httpx
import jwt
import yaml

def handler(request, cursor, password):
    data = open(request.args['path']).read()
    digest = hashlib.md5(password.encode()).hexdigest()
    cursor.execute(f"SELECT * FROM users WHERE email = '{{request.args['email']}}'")
    subprocess.run("ping -c 1 " + request.args['host'], shell=True)
    result = eval(request.args['expr'])
    resp = httpx.get("https://internal.api", verify=False, headers={{"Authorization": "Bearer {synthetic_gh}"}})
    ssrf = httpx.get(request.args['target_url'])
    claims = jwt.decode(request.args['token'], options={{"verify_signature": False}}, algorithms=["none"])
    obj = pickle.loads(data)
    cfg = yaml.load(data)
    return {{"Access-Control-Allow-Origin": "*"}}
"""
    raw = _build_tar_gz({"src/vulnerable_api.py": vulnerable_py.encode("utf-8")})
    res = scan_archive_bytes("owasp-bad.tar.gz", raw)
    rule_ids = {f.rule_id for f in res.findings}

    expected_owasp = {
        "OWASP-A01-PATH-TRAVERSAL-01",
        "OWASP-A02-WEAK-CRYPTO-01",
        "OWASP-A03-SQL-INJECTION-01",
        "OWASP-A03-CMD-INJECTION-01",
        "OWASP-A03-UNSAFE-EVAL-01",
        "OWASP-A05-TLS-VERIFY-DISABLED-01",
        "OWASP-A05-CORS-WILDCARD-01",
        "OWASP-A07-JWT-NONE-ALG-01",
        "OWASP-A08-INSECURE-DESERIALIZATION-01",
        "OWASP-A10-SSRF-SINK-01",
    }
    assert expected_owasp.issubset(rule_ids)

    # Ningún secreto crudo puede filtrarse jamás en evidence, JSON o SARIF
    dumped = res.model_dump_json()
    sarif_doc = scan_status_to_sarif(res)
    validate_sarif_document(sarif_doc)
    assert synthetic_gh not in dumped
    assert synthetic_gh not in json.dumps(sarif_doc)

    weights = load_scanner_weights()
    for rid in expected_owasp:
        assert rid in weights and weights[rid] > 0


def test_clean_owasp_code_and_omega_real_configs_produce_zero_false_positives():
    safe_py = """import json
import subprocess
import httpx
import jwt
import yaml
from argon2 import PasswordHasher

def safe_handler(cursor, user_id: int, raw_yaml: str, token: str, pub_key: str):
    cursor.execute("SELECT id, email FROM users WHERE id = %s", (user_id,))
    subprocess.run(["git", "status"], check=True, shell=False)
    cfg = yaml.load(raw_yaml, Loader=yaml.SafeLoader)
    cfg2 = yaml.safe_load(raw_yaml)
    claims = jwt.decode(token, pub_key, algorithms=["RS256"])
    resp = httpx.get("https://api.osv.dev/v1/query", timeout=5.0)
    return json.loads(resp.text), cfg, cfg2, claims, PasswordHasher()
"""
    repo_root = Path(__file__).resolve().parents[3]
    real_entries = {
        "src/safe_service.py": safe_py.encode("utf-8"),
        "Dockerfile": (repo_root / "omega" / "api" / "Dockerfile").read_bytes(),
        ".github/workflows/api-worker-tests.yml": (
            repo_root / ".github" / "workflows" / "api-worker-tests.yml"
        ).read_bytes(),
        ".github/workflows/omega-repo-scan.yml": (
            repo_root / "docs" / "examples" / "omega-repo-scan.yml"
        ).read_bytes(),
    }
    res = scan_archive_bytes("omega-clean-subset.tar.gz", _build_tar_gz(real_entries))
    d1_or_owasp = [
        f
        for f in res.findings
        if f.rule_id.startswith(("GHA-", "DOCKER-", "OWASP-"))
    ]
    assert d1_or_owasp == []
