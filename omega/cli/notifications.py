"""Explicit delivery of an aggregate local scan summary."""

import json
import os
from pathlib import Path
import re
import urllib.error
import urllib.parse
import urllib.request

from remediation import REPOSITORY, _github_api

MAX_REPORT_BYTES = 4 * 1024 * 1024
SEVERITIES = ("CRITICAL", "HIGH", "MEDIUM", "LOW")


def summarize_report(path: Path) -> str:
    with path.open("rb") as report_file:
        raw = report_file.read(MAX_REPORT_BYTES + 1)
    if len(raw) > MAX_REPORT_BYTES:
        raise ValueError("El informe supera el tamaño admitido.")
    report = json.loads(raw)
    findings = report.get("findings") if isinstance(report, dict) else None
    if not isinstance(findings, list):
        raise ValueError("Usa la salida JSON de un análisis OMEGA.")
    counts = dict.fromkeys(SEVERITIES, 0)
    for finding in findings:
        severity = finding.get("severity") if isinstance(finding, dict) else None
        if isinstance(severity, str) and severity in counts:
            counts[severity] += 1
    return "OMEGA · Resumen de revisión\n" + "\n".join(f"{key}: {value}" for key, value in counts.items())


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def _destination(env: str, host_pattern: str, path_prefix: str | None = None) -> str:
    url = os.getenv(env, "")
    parts = urllib.parse.urlsplit(url)
    if (parts.scheme != "https" or not re.fullmatch(host_pattern, parts.hostname or "")
            or parts.port not in (None, 443) or parts.username or parts.password
            or parts.fragment or (path_prefix and not parts.path.startswith(path_prefix))):
        raise ValueError(f"Configura un destino válido en {env}.")
    return url


def notify(args) -> None:
    summary = summarize_report(Path(args.report))
    if args.channel == "github":
        repo = args.repository or ""
        if not REPOSITORY.fullmatch(repo) or repo.endswith(("/.", "/..")):
            raise ValueError("Para GitHub indica --repository propietario/repositorio.")
        _github_api(f"repos/{repo}/issues", "POST", {"title": "OMEGA · Revisión", "body": summary})
        return
    if args.repository:
        raise ValueError("--repository solo se usa para GitHub.")
    headers = {"Content-Type": "application/json"}
    if args.channel == "slack":
        url = _destination("OMEGA_SLACK_WEBHOOK_URL", r"hooks\.slack(?:-gov)?\.com", "/services/")
        body = {"text": summary}
    elif args.channel == "teams":
        url = _destination(
            "OMEGA_TEAMS_WEBHOOK_URL",
            r"[a-z0-9][a-z0-9.-]*\.(?:logic\.azure\.com|api\.powerplatform\.com)",
        )
        body = {"type": "message", "attachments": [{
            "contentType": "application/vnd.microsoft.card.adaptive",
            "content": {
                "type": "AdaptiveCard", "version": "1.2",
                "body": [{"type": "TextBlock", "text": line, "wrap": True} for line in summary.splitlines()],
            },
        }]}
    else:
        url = _destination("OMEGA_JIRA_URL", r"[a-z0-9][a-z0-9-]*\.atlassian\.net")
        project = os.getenv("OMEGA_JIRA_PROJECT", "")
        token = os.getenv("OMEGA_JIRA_TOKEN", "")
        email = os.getenv("OMEGA_JIRA_EMAIL", "")
        if not re.fullmatch(r"[A-Z][A-Z0-9]{1,19}", project) or not token or not email:
            raise ValueError("Configura OMEGA_JIRA_PROJECT, OMEGA_JIRA_EMAIL y OMEGA_JIRA_TOKEN.")
        import base64

        headers["Authorization"] = "Basic " + base64.b64encode(f"{email}:{token}".encode()).decode("ascii")
        host = urllib.parse.urlsplit(url).hostname
        url = f"https://{host}/rest/api/3/issue"
        body = {"fields": {
            "project": {"key": project},
            "issuetype": {"name": os.getenv("OMEGA_JIRA_ISSUE_TYPE") or "Task"},
            "summary": "OMEGA · Revisión",
            "description": {"type": "doc", "version": 1, "content": [
                {"type": "paragraph", "content": [{"type": "text", "text": line}]}
                for line in summary.splitlines()
            ]},
        }}
    request = urllib.request.Request(url, data=json.dumps(body).encode("utf-8"), headers=headers, method="POST")
    try:
        with urllib.request.build_opener(_NoRedirect()).open(request, timeout=10):
            return
    except urllib.error.HTTPError as exc:
        raise ValueError(f"El destino devolvió HTTP {exc.code}.") from None
    except OSError:
        raise ValueError("No se pudo conectar al destino configurado.") from None
