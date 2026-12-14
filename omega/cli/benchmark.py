"""Measure the offline scanner on a versioned corpus of labelled repository snapshots."""

import argparse
import json
from pathlib import Path
from time import perf_counter

from omega_cli import DEFAULT_MAX_BYTES, SEVERITY_ORDER, run_offline_scan


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("corpus", type=Path, help="Catálogo JSON con id, archive y expected_signal por caso")
    parser.add_argument("--threshold", choices=SEVERITY_ORDER, default="HIGH")
    args = parser.parse_args()
    root = args.corpus.resolve().parent
    if args.corpus.stat().st_size > 512 * 1024:
        parser.error("El catálogo supera 512 KiB.")
    entries = json.loads(args.corpus.read_text(encoding="utf-8"))
    if not isinstance(entries, list) or not 1 <= len(entries) <= 200:
        parser.error("El catálogo debe contener entre 1 y 200 casos.")
    counts = {"tp": 0, "fp": 0, "tn": 0, "fn": 0}
    cases = []
    identifiers = set()
    started = perf_counter()
    for entry in entries:
        if (not isinstance(entry, dict) or not isinstance(entry.get("id"), str)
                or not isinstance(entry.get("archive"), str) or type(entry.get("expected_signal")) is not bool):
            parser.error("Cada caso requiere id y archive de texto y expected_signal booleano.")
        identifier = entry["id"]
        if identifier in identifiers or not identifier.isascii() or not identifier.replace("-", "").isalnum():
            parser.error("Los identificadores deben ser únicos y contener letras, números o guiones.")
        identifiers.add(identifier)
        archive = (root / entry["archive"]).resolve()
        if not archive.is_relative_to(root) or not archive.name.endswith((".tgz", ".tar.gz")):
            parser.error("Usa archivos tar.gz o tgz dentro del directorio del catálogo.")
        with archive.open("rb") as stream:
            content = stream.read(DEFAULT_MAX_BYTES + 1)
        findings = run_offline_scan(content)["findings"]
        detected = any(SEVERITY_ORDER[f["severity"]] >= SEVERITY_ORDER[args.threshold] for f in findings)
        expected = entry["expected_signal"]
        outcome = ("t" if expected == detected else "f") + ("p" if detected else "n")
        counts[outcome] += 1
        cases.append({"id": identifier, "outcome": outcome})
    tp, fp, tn, fn = (counts[name] for name in ("tp", "fp", "tn", "fn"))
    metrics = {
        "precision": tp / (tp + fp) if tp + fp else None,
        "recall": tp / (tp + fn) if tp + fn else None,
        "false_positive_rate": fp / (fp + tn) if fp + tn else None,
    }
    print(json.dumps({"threshold": args.threshold, "counts": counts, "metrics": metrics,
                      "elapsed_seconds": round(perf_counter() - started, 3), "cases": cases}, indent=2))


if __name__ == "__main__":
    main()
