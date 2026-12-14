"""Local credential review of bounded Git history, without executing repository hooks."""

from pathlib import Path
import re
import subprocess
from threading import Timer

from repo_scanner import _redact_inline_secrets, _run_credential_detectors
from schemas import ScanFinding

MAX_PATCH_BYTES = 8 * 1024 * 1024
MAX_FINDINGS = 250
HUNK = re.compile(r"^@@ .*? \+(\d+)(?:,\d+)? @@")
COMMIT = re.compile(r"^OMEGA-COMMIT ([0-9a-f]{40,64})$")


def scan_git_history(root: Path, commits: int) -> tuple[list[ScanFinding], list[str]]:
    command = [
        "git", "--no-pager", "-c", "core.fsmonitor=false", "-c", "core.quotePath=false",
        "log", "HEAD", f"--max-count={commits}", "--format=OMEGA-COMMIT %H", "--patch",
        "--unified=0", "--root", "--no-ext-diff", "--no-textconv", "--no-show-signature",
        "--no-color", "--no-renames", "--submodule=short", "--src-prefix=a/", "--dst-prefix=b/", "--",
    ]
    try:
        process = subprocess.Popen(command, cwd=root, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    except OSError as exc:
        raise ValueError("Git es necesario para revisar el historial.") from exc
    timed_out = False

    def stop_at_deadline() -> None:
        nonlocal timed_out
        if process.poll() is None:
            timed_out = True
            process.kill()

    timer = Timer(15, stop_at_deadline)
    timer.start()
    with process:
        try:
            patch = process.stdout.read(MAX_PATCH_BYTES + 1)
            truncated = len(patch) > MAX_PATCH_BYTES
            if truncated and process.poll() is None:
                process.kill()
            process.wait()
        finally:
            timer.cancel()

    if process.returncode and not (truncated or timed_out):
        raise ValueError("No se pudo leer el historial Git de HEAD.")

    findings: list[ScanFinding] = []
    commit = ""
    path = ""
    line_number = None
    # A partial line can contain only the prefix of a credential.
    if truncated or timed_out:
        patch = patch[:MAX_PATCH_BYTES].rpartition(b"\n")[0]
    for line in patch.decode("utf-8", errors="replace").splitlines():
        marker = COMMIT.fullmatch(line)
        if marker:
            commit, path, line_number = marker[1], "", None
        elif line.startswith("diff --git "):
            path, line_number = "", None
        elif path and (hunk := HUNK.match(line)):
            line_number = int(hunk[1])
        elif line_number is not None and line.startswith("+"):
            _run_credential_detectors(
                f"git-history/{commit}/{path}", line[1:], findings, first_line=line_number,
            )
            line_number += 1
            if len(findings) >= MAX_FINDINGS:
                break
        elif line.startswith(("+++ b/", '+++ "b/')):
            raw_path = line.removeprefix("+++ ").strip('"').removeprefix("b/")
            path = _redact_inline_secrets(raw_path)[:240]

    limits = [f"Historial local de HEAD revisado hasta {commits} commits."]
    if truncated or timed_out or len(findings) >= MAX_FINDINGS:
        limits.append("La revisión del historial alcanzó un límite de tamaño, tiempo o hallazgos.")
    return findings[:MAX_FINDINGS], limits
