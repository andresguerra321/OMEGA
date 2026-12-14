# OMEGA — Plan de Implementación: Rol Developer («Seguridad de Código»)

- **Fecha:** 13 de diciembre de 2026
- **Rama de trabajo:** `feat/dev-escudo` (desde `develop`)
- **Nombre visible en interfaz:** «Seguridad de Código»
- **Paquete npm del CLI:** `@omega-security/cli`
- **Lenguaje honesto obligatorio:** «sin señales detectadas con las reglas actuales» (nunca «seguro» ni «garantizado»).

## Alcance del módulo y estado

El rol Developer concentra en **Proyectos** el escaneo de repositorios, el inventario y SBOM, los hallazgos y su triaje, las políticas, el monitoreo continuo, la auditoría de la estación, los reportes y la integración con GitHub. La CLI y la Action llevan el mismo flujo al entorno de desarrollo y a CI. El catálogo de capacidades existentes queda en [Producto Developer](developer_producto.md).

| Fase | Entrega | Estado |
|---|---|---|
| D1 | Auditoría de CI/CD, contenedores y reglas OWASP | Implementada en la rama de trabajo. |
| D2 | Revisión de instrucciones de agentes y configuraciones MCP | Implementada en la rama de trabajo. |
| D3 | Revisión de dependencias en PR, Check Run y `omega check` | Implementada. El PR privado de prueba pasó de rojo a verde con el escáner local y conservó un solo comentario. |
| D4 | Preparación y publicación de v2.3.0 | Versiones y notas preparadas. Pendientes el webhook automático, el QA de release y la coordinación con Legal. |
| D5 | Distribución del CLI y GitHub Action | Empaquetado y workflow manual preparados. Publicación y acceso a los canales externos pendientes. |
| D6 | Profundidad del análisis, remediación e integraciones | Historial, OSV, propuestas locales y envíos agregados disponibles en la rama. Pendientes la curación del corpus real, la validación con destinos y la verificación criptográfica de procedencia. |
| D7 | Extensión de VS Code, línea base Windows y mejoras de GitHub App | Extensión local, controles nativos y diagnóstico de Checks implementados. Instalación de la extensión y verificación en un equipo Windows pendientes. |

La línea base de D1 a D3 comprendió 309 pruebas Maven, 231 pruebas de Python/CLI aprobadas y una omitida por permisos de Windows, y 123 pruebas de frontend con build y lint. El [PR de demostración](https://github.com/andresguerra321/omegaprueba/pull/2) confirmó la publicación en GitHub. Las entregas automáticas del webhook quedaron pendientes tras respuestas 502 del túnel configurado.

## Decisiones confirmadas

1. **Reglas OWASP Top 10:2021 y controles OWASP ASVS adelantados desde `v2.3.0`:**
   - Ampliación de `omega/api/owasp_rules.py` e integración directa en `repo_scanner.py` + `sarif_exporter.py` para análisis estático de código fuente sin ejecución (`A01` Path Traversal/Access Control, `A02` Fallos criptográficos/TLS deshabilitado, `A03` Inyección SQL/Command/XSS/Eval, `A05` Configuración insegura/CORS/Debug, `A07` JWT `alg:none`/sesiones inseguras, `A08` Integridad de software/datos, `A10` SSRF).
   - Controles OWASP ASVS en endpoints Java/Python (aislamiento estricto por tenant, validación de entradas y caracteres de control, cero secretos en logs/DB/SARIF/PDF, límites de tamaño/profundidad/tiempo).
2. **Permisos de GitHub App:**
   - Lectura de contenido del repositorio. La App usa el permiso de Pull requests para publicar o actualizar su comentario.
   - D3 publica Checks cuando el backend activa `OMEGA_GITHUB_CHECK_RUNS_ENABLED` y la instalación concede `checks:write`.
   - D6 requiere consentimiento para crear ramas y PRs de corrección, más los permisos de escritura correspondientes.
3. **Consultas externas a OSV:**
   - D3 consulta avisos `MAL-*` por paquete. D6 amplía la cobertura a vulnerabilidades conocidas. `--offline` ejecuta las reglas locales.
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
- **Criterio de cierre:** casos positivos y negativos por regla, corpus limpio y manejo acotado de YAML no confiable. Los hallazgos aparecen en Triaje y en las exportaciones correspondientes.

### D2 · Guardia de agentes de IA y MCP (`v2.3.0`)
- **Archivos analizados:** `.cursorrules`, `.cursor/rules/**`, `AGENTS.md`, `CLAUDE.md`, `.github/copilot-instructions.md`, `.windsurfrules`, `.clinerules`, `.mcp.json`, `.vscode/mcp.json`, `.cursor/mcp.json`, `.claude/settings*.json`.
- **Reglas:**
  - `AGENT-HIDDEN-UNICODE-01` (35) — caracteres invisibles/control/tag `U+E0000` o bidi override, permitiendo emoji legítimos.
  - `AGENT-MCP-REMOTE-EXEC-01` (35) — servidores MCP que descargan y ejecutan código remoto.
  - `AGENT-MCP-UNPINNED-01` (15) — `npx -y` o `uvx` sin versión fija.
  - `AGENT-MCP-SECRET-ARGS-01` (30) — credenciales en argumentos/env de MCP (cero valores almacenados).
  - `AGENT-PERMS-OPEN-01` (20, severidad `MEDIUM` / revisar) — permisos abiertos o confirmaciones desactivadas.
  - `AGENT-EXFIL-INSTRUCTION-01` (30, severidad `MEDIUM` / revisar) — instrucciones de exfiltración a URLs externas.
- **Criterio de cierre:** archivos legítimos y casos de riesgo cubiertos, valores sensibles redactados y señales heurísticas identificadas como casos para revisión.

### D3 · Revisión de dependencias en PR y `omega check` (`v2.3.0`)
- Detección de delta en manifiestos y lockfiles (`package-lock.json`, `yarn.lock`, `pnpm-lock.yaml`, `requirements*.txt`, `poetry.lock`, `Cargo.lock`, `go.sum`, `pom.xml`).
- Evaluación de paquetes nuevos/actualizados con reglas `PKG-*` y comentario único saneado (`<!-- omega-scan-pr -->`).
- Check Run **opt-in** con `checks:write` concedido a la instalación y la bandera del backend habilitada. La conclusión usa la política del tenant.
- Comando `omega check <ecosistema>:<paquete>@<versión>` (`--json`, `--offline`, caché 300 s, timeout 5 s).
- Plantilla pre-commit y ejemplo actualizado en `docs/examples/omega-repo-scan.yml`.
- **Criterio de cierre:** un cambio de dependencias inicia la revisión, una señal por encima del umbral cambia el resultado y la corrección actualiza el mismo comentario. La integración automática requiere una entrega válida del webhook y respeta el anti-replay.

### D4 · Cierre de v2.3.0

1. Cerrar la integración D3 con un endpoint HTTPS estable para el webhook, el repositorio de prueba vinculado al tenant de demo y la bandera de Checks habilitada en ese entorno. Registrar en GitHub una entrega satisfactoria del evento `pull_request` y verificar que la actualización del PR produzca el resultado esperado.
2. Sincronizar la versión en frontend, Tauri y el sensor Rust. Preparar el changelog, las notas del release y la guía de configuración de Developer.
3. Completar QA del flujo Developer desde Proyectos y CLI hasta comentario, Checks y SARIF. Guardar evidencia de QA y actualizar la guía y el material de demo.
4. Coordinar la salida compartida con Legal. Con autorización de publicación, integrar las ramas de trabajo en `develop`, promover a `main` y crear el tag `v2.3.0`.

**Se cierra cuando** el flujo automático de PR, la compilación distribuible y las suites de release están verificados, y las notas y el tag aprobado corresponden a esa misma versión.

### D5 · Distribución y adopción (v2.4.0)

1. Empaquetar `@omega-security/cli` para instalar o ejecutar con `npx`. Documentar el requisito de Python según el empaquetado elegido, el uso de tokens `REPO_SCAN` y los ejemplos de `scan` y `check`. Fijar dependencias y publicar con procedencia verificable tras confirmar acceso al ámbito npm.
2. Preparar la Action independiente con `action.yml` en la raíz, README de integración, referencias por SHA y compatibilidad con SARIF. Coordinar el alta de `omega-scan-action` y su eventual publicación en Marketplace.
3. Documentar divulgación responsable con aviso previo al proyecto afectado, preparar la insignia «Escaneado con OMEGA» sin exponer hallazgos y recoger feedback de repositorios voluntarios. Medir instalaciones del CLI, ejecuciones de la Action y usuarios activos con telemetría agregada Zero-PII, según los datos disponibles.

**Se cierra cuando** una persona puede instalar o ejecutar el CLI desde un entorno limpio y configurar la Action en un repositorio propio siguiendo la guía. Registrar qué canales de distribución se autorizaron y cuáles quedan pendientes.

El [manual de distribución](repo_scanner.md#preparar-la-distribución-del-cli-y-la-action) incluye los comandos para preparar y revisar ambos artefactos sin publicarlos.

### D6 · Profundidad y corrección (v2.4.0)

1. Ampliar la detección de secretos al historial Git, incluir nuevos formatos y calibrar la entropía. Conservar el hallazgo redactado y los datos mínimos de corrección.
2. Incorporar vulnerabilidades conocidas de OSV para las versiones inventariadas, documentar licencias y señalar el alcance que se pueda inferir a partir de importaciones. Integrar resultados con SBOM, políticas, triaje y reportes.
3. Generar propuestas de parche revisables para fijar Actions por SHA y actualizar versiones. Habilitar la apertura de un PR únicamente con consentimiento y permisos aprobados. Mantener un registro de cambios y de su validación.
4. Publicar metodología y resultados reproducibles con incidentes públicos y un corpus limpio. Medir precisión, exhaustividad y falsos positivos. Mantener los resultados del corpus sintético como referencia interna.
5. Incorporar datos de procedencia y attestations cuando la fuente los ofrezca, y mostrar licencias conocidas o pendientes de revisión.
6. Incorporar integraciones con Slack, Teams, Jira e issues de GitHub según el orden de adopción. Cada destino debe respetar el alcance del tenant y recibir solo el resumen autorizado.

**Se cierra cuando** los nuevos hallazgos se pueden revisar en el mismo flujo Developer, los parches y envíos respetan el consentimiento y la publicación del benchmark incluye sus límites y método de reproducción.

El [ejecutor del benchmark](developer_benchmark.md) calcula las métricas sobre snapshots etiquetados. Falta reunir el corpus real con licencias verificadas y publicar la medición.

### D7 · Ampliaciones posteriores

- **VS Code:** acceso a escaneo y revisión de hallazgos desde el editor, reutilizando CLI, reglas y políticas.
- **Windows:** revisión de controles de la estación con una línea base de referencia y mapeo contra las reglas OWASP ya existentes. Priorizar verificaciones de solo lectura y documentar cobertura.
- **GitHub App:** priorizar mejoras con datos de uso y operación. Candidatos iniciales: visibilidad de entregas de webhooks, reintentos y diagnóstico de permisos por instalación.

**Se cierra por entrega** después de acordar alcance y criterios de aceptación de cada ampliación.

## Orden de trabajo

1. Acordar el alcance restante y ejecutar las tareas de implementación y documentación.
2. Retomar la validación cuando se cierre el alcance de trabajo acordado. El QA de release incluye suites de Java, worker/CLI y frontend, build, lint y comprobaciones manuales de los flujos que cambien.
3. Validar aislamiento por tenant y ausencia de valores sensibles en logs, comentarios, SARIF, JSON y PDF. Toda migración nueva requiere prueba Flyway y reversa documentada.
4. Coordinar permisos externos y publicación en el punto en que cada entrega los necesite. La siguiente dependencia operativa de D3 es contar con un webhook accesible y vinculado al entorno de prueba.

## Decisiones operativas pendientes

| Cuándo | Qué se confirma |
|---|---|
| Antes de retomar la validación automática | Entorno que recibirá webhooks, URL HTTPS estable y vinculación de la instalación de GitHub al tenant de demo. GitHub ya concedió escritura en Checks para `omegaprueba`. |
| Antes de publicar v2.3.0 | Validación de Developer, coordinación con Legal y autorización para fusión y publicación. |
| Antes de distribuir v2.4.0 | Acceso al ámbito npm, propietario del repositorio de la Action y canales de publicación que se usarán. Marketplace y la insignia pueden calendarizarse aparte si hace falta. |
| Antes de activar remediación o integraciones | Permisos de escritura y consentimiento por entorno, repositorio o destino, según la capacidad. |
