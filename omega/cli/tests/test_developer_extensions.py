import io
import json
from pathlib import Path
import shutil
import subprocess
import sys

import pytest

_REPO_ROOT = Path(__file__).resolve().parents[3]
if str(_REPO_ROOT) not in sys.path:
    sys.path.insert(0, str(_REPO_ROOT))

from omega.cli.omega_cli import main  # noqa: E402


def test_history_finds_removed_credential_with_redaction(tmp_path):
    if shutil.which("git") is None:
        pytest.skip("Git no está disponible")
    git = ["git", "-C", str(tmp_path)]
    subprocess.run([*git, "init", "-q"], check=True, capture_output=True)
    configuration = [
        "-c", "user.name=OMEGA Fixture", "-c", "user.email=fixture@invalid.test",
        "-c", "commit.gpgSign=false",
    ]
    filename = tmp_path / "settings.py"
    credential = "omega_scan_" + "A1b2C3d4E5f6G7h8I9j0"
    filename.write_text(f'VALUE = "{credential}"\n', encoding="utf-8")
    subprocess.run([*git, "add", "settings.py"], check=True, capture_output=True)
    subprocess.run([*git, *configuration, "commit", "-qm", "add fixture"], check=True, capture_output=True)
    filename.write_text("VALUE = None\n", encoding="utf-8")
    subprocess.run([*git, "add", "settings.py"], check=True, capture_output=True)
    subprocess.run([*git, *configuration, "commit", "-qm", "remove fixture"], check=True, capture_output=True)
    output = io.StringIO()
    assert main(
        ["scan", str(tmp_path), "--offline", "--git-history", "2", "--format", "json", "--fail-on", "HIGH"],
        stdout=output, stderr=io.StringIO(),
    ) == 1
    result = json.loads(output.getvalue())
    assert len(result["findings"]) == 1
    assert result["findings"][0]["location"].endswith("/settings.py:1")
    assert credential not in output.getvalue()


def test_remediation_proposes_local_patch_without_rewriting_file(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    manifest = Path("requirements.txt")
    original = "requests==2.32.3\n"
    manifest.write_text(original, encoding="utf-8")
    output = io.StringIO()
    assert main(
        ["remediate", manifest.name, "--package", "requests==2.32.3", "--to", "2.32.4"],
        stdout=output, stderr=io.StringIO(),
    ) == 0
    assert "+requests==2.32.4" in output.getvalue()
    assert manifest.read_text(encoding="utf-8") == original


def test_notification_summary_excludes_details(tmp_path):
    from notifications import summarize_report

    report = tmp_path / "demo.json"
    report.write_text(json.dumps({"findings": [{"severity": "HIGH", "evidence": "sensitive"}]}), encoding="utf-8")
    result = summarize_report(report)
    assert "HIGH: 1" in result
    assert "sensitive" not in result
