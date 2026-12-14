"""Prepara paquetes del CLI y de la Action sin publicar ni instalar dependencias."""

from pathlib import Path
import argparse
import shutil

CLI = Path(__file__).resolve().parent
ROOT = CLI.parents[1]
API_FILES = (
    "agent_guard_scanner.py", "archive_safety.py", "cicd_docker_scanner.py",
    "dependency_delta.py", "evasion_intelligence.py", "openssf_feed.py",
    "owasp_rules.py", "registry_clients.py", "repo_scanner.py",
    "repo_scanner_weights.json", "sarif_exporter.py", "schemas.py",
)
CLI_FILES = (
    "omega_cli.py", "terminal_ui.py", "git_history.py", "remediation.py",
    "notifications.py", "requirements.lock",
)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("kind", choices=("npm", "action"))
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    output = args.destination.resolve()
    if output.exists():
        parser.error("Elige un directorio de salida nuevo.")
    for folder, files in (("api", API_FILES), ("cli", CLI_FILES)):
        target = output / "omega" / folder
        target.mkdir(parents=True)
        for name in files:
            shutil.copy2(CLI.parent / folder / name, target / name)
    distribution = CLI / "distribution"
    if args.kind == "npm":
        for name in ("package.json", "omega.cjs", "README.md"):
            shutil.copy2(distribution / name, output / name)
    else:
        shutil.copy2(ROOT / ".github/actions/omega-scan/action.yml", output / "action.yml")
        shutil.copy2(distribution / "action-readme.md", output / "README.md")


if __name__ == "__main__":
    main()
