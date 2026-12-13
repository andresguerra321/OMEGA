# OMEGA — Plan de Implementación: Rol Developer («Seguridad de Código»)

- **Fecha:** 13 de diciembre de 2026
- **Rama de trabajo:** `feat/dev-escudo` (desde `develop`)
- **Nombre visible en interfaz:** «Seguridad de Código»
- **Paquete npm del CLI:** `@omega-security/cli`
- **Lenguaje honesto obligatorio:** «sin señales detectadas con las reglas actuales» (nunca «seguro» ni «garantizado»).

## Decisiones confirmadas

1. **Reglas OWASP Top 10:2021 y controles OWASP ASVS adelantados desde `v2.3.0`:**
   - Ampliación de `omega/api/owasp_rules.py` e integración directa en `repo_scanner.py` + `sarif_exporter.py` para análisis estático de código fuente sin ejecución (`A01` Path Traversal/Access Control, `A02` Fallos criptográficos/TLS deshabilitado, `A03` Inyección SQL/Command/XSS/Eval, `A05` Configuración insegura/CORS/Debug, `A07` JWT `alg:none`/sesiones inseguras, `A08` Integridad de software/datos, `A10` SSRF).
   - Controles OWASP ASVS en endpoints Java/Python (aislamiento estricto por tenant, validación de entradas y caracteres de control, cero secretos en logs/DB/SARIF/PDF, límites de tamaño/profundidad/tiempo).
2. **Permisos de GitHub App:**
   - **Solo lectura por defecto** (comentario único saneado en PR + CLI/Action SARIF).
   - `checks:write` (Check Run en `D3`) y `contents:write` + `pull_requests:write` (PRs de corrección automática en `D6`) son estrictamente **opt-in** por instalación/proyecto.
3. **Consultas externas a OSV (`D6`):**
   - Permitidas hacia `api.osv.dev` por defecto y desactivadas estrictamente cuando se ejecuta `--offline`.
4. **Landing:**
   - Repositorio independiente `OMEGA-landing`; `omega-landing/` eliminada del monorepo `OMEGA`.

## Fases del rol Developer

### D1 + OWASP · Auditoría de CI/CD, contenedores y OWASP Top 10 (`v2.3.0`)
- **Archivos analizados:** `.github/workflows/*.yml|*.yaml`, `Dockerfile`, `Dockerfile.*`, `*.dockerfile` y archivos de código fuente del repositorio (para reglas estáticas OWASP Top 10).
- **Reglas CI/CD y Docker:**
  - `GHA-UNPINNED-ACTION-01` (15)
  - `GHA-PRT-CHECKOUT-01` (35)
  - `GHA-EXPR-INJECTION-01` (30)
  - `GHA-PERMS-BROAD-01` (20)
  - `DOCKER-CURL-PIPE-SH-01` (30)
  - `DOCKER-ROOT-USER-01` (10)
  - `DOCKER-LATEST-TAG-01` (10)
  - `DOCKER-ADD-REMOTE-01` (15)
- **Reglas estáticas OWASP Top 10 integradas al scanner y SARIF 2.1.0:**
  - `OWASP-A01-PATH-TRAVERSAL-01`, `OWASP-A02-WEAK-CRYPTO-01`, `OWASP-A03-SQL-INJECTION-01`, `OWASP-A03-CMD-INJECTION-01`, `OWASP-A03-UNSAFE-EVAL-01`, `OWASP-A05-TLS-VERIFY-DISABLED-01`, `OWASP-A05-CORS-WILDCARD-01`, `OWASP-A07-JWT-NONE-ALG-01`, `OWASP-A08-INSECURE-DESERIALIZATION-01`, `OWASP-A10-SSRF-SINK-01`.
- **Seguridad del parser:** Parser YAML seguro en RAM (`yaml.safe_load` + límites estrictos de bytes, líneas, alias y profundidad recursiva contra bombas YAML), `SCAN_TTL_SECONDS = 600`, Zero-Retention, exportación SARIF <= 5.000 hallazgos y remediación en español (pasos 1 a 3).

### D2 · Guardia de agentes de IA y MCP (`v2.3.0`)
- **Archivos analizados:** `.cursorrules`, `.cursor/rules/**`, `AGENTS.md`, `CLAUDE.md`, `.github/copilot-instructions.md`, `.windsurfrules`, `.clinerules`, `.mcp.json`, `.vscode/mcp.json`, `.cursor/mcp.json`, `.claude/settings*.json`.
- **Reglas:**
  - `AGENT-HIDDEN-UNICODE-01` (35) — caracteres invisibles/control/tag `U+E0000` o bidi override, permitiendo emoji legítimos.
  - `AGENT-MCP-REMOTE-EXEC-01` (35) — servidores MCP que descargan y ejecutan código remoto.
  - `AGENT-MCP-UNPINNED-01` (15) — `npx -y` o `uvx` sin versión fija.
  - `AGENT-MCP-SECRET-ARGS-01` (30) — credenciales en argumentos/env de MCP (cero valores almacenados).
  - `AGENT-PERMS-OPEN-01` (20, severidad `MEDIUM` / revisar) — permisos abiertos o confirmaciones desactivadas.
  - `AGENT-EXFIL-INSTRUCTION-01` (30, severidad `MEDIUM` / revisar) — instrucciones de exfiltración a URLs externas.

### D3 · Revisión de dependencias en PR y `omega check` (`v2.3.0`)
- Detección de delta en manifiestos y lockfiles (`package-lock.json`, `yarn.lock`, `pnpm-lock.yaml`, `requirements*.txt`, `poetry.lock`, `Cargo.lock`, `go.sum`, `pom.xml`).
- Evaluación de paquetes nuevos/actualizados con reglas `PKG-*` y comentario único saneado (`<!-- omega-scan-pr -->`).
- Check Run **opt-in** cuando la instalación tenga `checks:write` habilitado y el proyecto lo active.
- Comando `omega check <ecosistema>:<paquete>@<versión>` (`--json`, `--offline`, caché 300 s, timeout 5 s).
- Plantilla pre-commit y ejemplo actualizado en `docs/examples/omega-repo-scan.yml`.

### D5 & D6 · Distribución `@omega-security/cli` y Profundidad (`v2.4.0`)
- Empaquetado `@omega-security/cli`, insignia sobria y documentación `npx`.
- Escaneo de secretos en historial git + entropía controlada sin guardar valores.
- Consulta OSV (`api.osv.dev`) para CVEs y advisories `MAL-*` (desactivada en `--offline`).
- Generador de parches / PRs de corrección automática **opt-in** (pinning de GitHub Actions por SHA y actualización de versiones).
