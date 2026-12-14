# OMEGA Repo Scanner (Análisis Estático y Contexto de Cadena de Suministro)

## Alcance y Principios
- **Solo análisis estático en RAM/tmpfs:** OMEGA nunca ejecuta `npm install`, `pip install`, `setup.py`, ni scripts de repositorios analizados.
- **Validación de archivos:** todo `.zip`, `.tar`, `.tgz` o `.tar.gz` pasa antes por `omega/api/archive_safety.py` (bloqueo de Zip-Slip, symlinks y bombas de descompresión).
- **Zero-Retention:** el contenido fuente no se guarda en PostgreSQL ni en disco persistente; los resultados en RAM expiran tras 10 minutos (`SCAN_TTL_SECONDS = 600`).

## Señales Implementadas (v1 + Contexto)
| Regla | Peso | Qué detecta |
|---|---|---|
| `NPM-POSTINSTALL-EXEC-01` | 35 | Scripts `preinstall`/`install`/`postinstall` con descarga o shell remoto. |
| `PYPI-SETUP-EXEC-01` | 35 | Llamadas a `subprocess`, `os.system`, `urlopen` o `exec` en `setup.py`. |
| `SECRET-EXFIL-01` | 25 | Referencias a webhooks o túneles externos de exfiltración. |
| `PKG-NEW-OR-RECENT-01` | 15 | Paquete publicado por primera vez hace menos de 14 días. |
| `PKG-MAINTAINER-CHANGE-01` | 25 | Cambio reciente de mantenedor/publicador en metadatos de registry. |
| `PKG-MALICIOUS-ADVISORY-01` | 50 | Coincidencia con advisory de paquete malicioso (`MAL-`). |
| `PKG-TEMPORAL-CHAIN-01` | 30 | Correlación temporal: cambio de mantenedor + script de instalación. |
| `GHA-UNPINNED-ACTION-01` | 15 | Acciones de terceros en GitHub Actions sin commit SHA completo de 40 caracteres. |
| `GHA-PRT-CHECKOUT-01` | 35 | Trigger `pull_request_target` combinado con checkout del código no confiable del PR. |
| `GHA-EXPR-INJECTION-01` | 30 | Interpolación directa de contexto externo (`pull_request.title`, `comment.body`, `head_ref`) en `run:`. |
| `GHA-PERMS-BROAD-01` | 20 | Permisos de `GITHUB_TOKEN` excesivos (`write-all`) o ausentes en el workflow. |
| `DOCKER-CURL-PIPE-SH-01` | 30 | Descarga remota (`curl`/`wget`) canalizada directamente a shell en `RUN`. |
| `DOCKER-ROOT-USER-01` | 10 | Etapa final del Dockerfile ejecutándose como `root` o sin `USER` no privilegiado. |
| `DOCKER-LATEST-TAG-01` | 10 | Imagen base sin etiqueta fija o con `:latest` (excluyendo `scratch` y alias multi-stage). |
| `DOCKER-ADD-REMOTE-01` | 15 | Instrucción `ADD` con URL remota sin `--checksum=sha256:...`. |
| `OWASP-A01-PATH-TRAVERSAL-01` | 25 | Operaciones de sistema de archivos alimentadas directamente con parámetros HTTP sin normalizar. |
| `OWASP-A02-WEAK-CRYPTO-01` | 20 | Cifrados obsoletos (`DES`, `RC4`, `AES-ECB`) o hashes rápidos (`MD5`, `SHA-1`) sobre contraseñas. |
| `OWASP-A03-SQL-INJECTION-01` | 35 | Consultas SQL construidas por concatenación o interpolación de cadenas. |
| `OWASP-A03-CMD-INJECTION-01` | 35 | Ejecución de comandos del sistema con `shell=True` o concatenación dinámica. |
| `OWASP-A03-UNSAFE-EVAL-01` | 30 | Evaluación dinámica (`eval`, `exec`, `new Function`) con entrada externa. |
| `OWASP-A05-TLS-VERIFY-DISABLED-01` | 25 | Desactivación explícita de validación de certificados TLS/SSL. |
| `OWASP-A05-CORS-WILDCARD-01` | 15 | Política CORS permisiva con comodín de origen (`*`). |
| `OWASP-A07-JWT-NONE-ALG-01` | 35 | Validación de firma JWT desactivada o algoritmo `none` permitido. |
| `OWASP-A08-INSECURE-DESERIALIZATION-01` | 30 | Deserialización insegura (`pickle`, `ObjectInputStream`, `yaml.load` sin `SafeLoader`). |
| `OWASP-A10-SSRF-SINK-01` | 25 | Solicitud HTTP saliente cuyo destino proviene directamente de parámetros del cliente. |
| `AGENT-HIDDEN-UNICODE-01` | 35 | Caracteres Unicode invisibles, controles bidireccionales o Tags `U+E0000` en archivos de agentes/MCP. |
| `AGENT-MCP-REMOTE-EXEC-01` | 35 | Servidores MCP que descargan y ejecutan código remoto al iniciar. |
| `AGENT-MCP-UNPINNED-01` | 15 | Invocación de servidores MCP con `npx -y` o `uvx` sin versión fija. |
| `AGENT-MCP-SECRET-ARGS-01` | 30 | Credenciales en texto plano en `args`, `env` o `headers` de MCP (redactadas al 100%). |
| `AGENT-PERMS-OPEN-01` | 20 | Permisos abiertos (`Bash(*)`, `dangerouslySkipPermissions`, `autoApprove: ["*"]`) — señal de revisión. |
| `AGENT-EXFIL-INSTRUCTION-01` | 30 | Directivas de exfiltración externa o evasión en instrucciones de agentes — señal de revisión. |

## Qué NO detecta y Límites Conocidos
- **Nunca certifica seguridad absoluta:** un puntaje `0/100` se reporta como *"Sin señales detectadas con las reglas actuales"*, nunca como *"repo seguro"*.
- **No analiza binarios compilados ni ejecución dinámica en sandbox.**
- **Falsos positivos conocidos:** paquetes legítimos recién publicados (`< 14` días) o compiladores nativos que usan `postinstall`/`setup.py` con `subprocess` para compilar extensiones.
- **Límites de APIs externas:** las consultas de metadatos a npm/PyPI usan timeout (`5s`), caché en RAM (`300s`) y degradan de forma elegante si no hay red (`None`).

## Salida SARIF 2.1.0 (`omega/api/sarif_exporter.py`)
- **Mapeo de severidad:** `CRITICAL` (`9.5`) y `HIGH` (`7.5`) → `error`; `MEDIUM` (`5.0`) → `warning`; `LOW` (`2.5`) → `note`.
- **Qué no cabe de forma nativa en SARIF estándar:** el puntaje global (`score` 0–100), el desglose por peso (`score_breakdown`), `limitations` y `zero_retention_notice` se conservan en `run.properties`, y `confidence` + `evidence` en `result.properties`.
- **Límites GitHub Code Scanning:** máx. `5,000` resultados por run (límite soft; `25,000` hard) y archivo comprimido `< 10 MB`. Toda ruta y evidencia se normaliza y sanea antes de emitir SARIF.

## Revisar un paquete desde la terminal

```sh
python omega/cli/omega_cli.py check npm:lodash@4.17.21
python omega/cli/omega_cli.py check npm:@scope/package@1.2.3 --json --fail-on HIGH
python omega/cli/omega_cli.py check pypi:requests@2.32.3 --offline
```

La consulta usa metadatos de npm y PyPI y avisos `MAL-*` de OSV para los ecosistemas admitidos. Los metadatos tienen un tiempo de espera de 5 segundos por consulta y una caché en RAM de 300 segundos durante la vida del proceso. `--offline` aplica las reglas locales. Con `--fail-on`, el código de salida es 1 cuando un hallazgo alcanza el umbral.

## Revisar dependencias de un pull request

GitHub App compara el ancestro común del PR con su último commit para identificar dependencias añadidas, actualizadas y eliminadas. Incluye manifiestos y lockfiles de npm, PyPI, Maven, Cargo y Go. Las consultas de paquetes se limitan a las versiones añadidas o modificadas. El comentario `omega-scan-pr` se actualiza sin adjuntar evidencia ni contenido analizado.

Para publicar el Check Run **OMEGA · Revisión de dependencias**, habilita `OMEGA_GITHUB_CHECK_RUNS_ENABLED=true` en el backend y aprueba el permiso **Checks: Read and write** para la instalación de GitHub App. `FAIL_PIPELINE` marca fallo cuando se alcanza el umbral del tenant. `MARK_ONLY` y `COMMENT_PR` publican un estado neutral ante una infracción. Configura el Check Run en la protección de rama de GitHub si quieres usarlo como requisito de fusión.

Para activar el flujo automático, apunta el webhook de la App a `https://<backend>/api/v1/integrations/github/webhook` y suscríbelo a **Pull request**. Configura el mismo secreto en GitHub y `OMEGA_GITHUB_WEBHOOK_SECRET` en el backend. Usa `OMEGA_GITHUB_PUBLIC_ORIGIN` con el origen HTTPS público para la vinculación web de la instalación. Desde el tenant Developer, vincula la instalación y revisa el estado de Checks en **GitHub, CLI y Tokens**. Una entrega de GitHub con respuesta satisfactoria confirma que el webhook llegó. Revisa el comentario y el Check del commit para confirmar que se completó el análisis.

El [workflow de ejemplo](examples/omega-repo-scan.yml) usa el token habitual `REPO_SCAN` de OMEGA. La [plantilla de pre-commit](examples/omega-pre-commit.yml) ejecuta el escaneo local en modo offline desde un checkout de OMEGA.

## Preparar la distribución del CLI y la Action

```sh
python omega/cli/build_distribution.py npm omega/cli/dist/npm
python omega/cli/build_distribution.py action omega/cli/dist/action
npm pack ./omega/cli/dist/npm --pack-destination ./omega/cli/dist
```

El paquete npm contiene una copia del escáner del checkout. Con Node.js 22 y un entorno virtual de Python 3.12 activo, `omega setup` instala las dependencias fijadas. Usa `OMEGA_PYTHON` si necesitas indicar el intérprete del entorno. La salida para la Action contiene `action.yml` en la raíz y una guía con la referencia por commit.

La publicación de `@omega-security/cli` usa el workflow manual `developer-npm-release.yml` desde `main`. En npm, el editor de confianza debe coincidir con ese workflow, el repositorio y el entorno `developer-npm-release`. Publicar la Action y anunciarla en Marketplace son pasos del repositorio independiente.

Para un README puedes usar [Escaneado con OMEGA](https://github.com/andresguerra321/OMEGA) como enlace al proyecto. El embudo Developer de `/api/v1/pilot/funnel` expone conteos del tenant para CLI, Action e identidades que iniciaron escaneos en los últimos 30 días. El escaneo offline se ejecuta localmente y las descargas npm son una métrica de distribución aparte.

## Historial, vulnerabilidades y remediación

```sh
omega scan . --offline --git-history 100 --format json --output omega.json
omega remediate requirements.txt --package requests==2.32.3 --to 2.32.4
omega notify github omega.json --repository owner/repo
```

El historial se revisa localmente hasta el número indicado de commits de `HEAD` con un máximo de 500. La revisión se limita al texto añadido, a 8 MiB de diferencias y a 15 segundos. Los resultados identifican la ubicación y redactan la credencial.

El worker y la consulta puntual cruzan versiones concretas con OSV. Una importación aparente de npm o PyPI aporta contexto para la revisión. La coincidencia por versión se conserva aunque no se localice una importación. El resultado de `check` distingue la licencia declarada por el registro y la existencia declarada de atestaciones npm. Esas dos señales requieren confirmar la versión y, para confiar en la procedencia, verificar la atestación por separado. [API de OSV](https://google.github.io/osv.dev/post-v1-querybatch/)

`omega remediate` genera un diff sin líneas de contexto. Admite referencias `uses:` en workflows y pines directos en `requirements*.txt`. Cuando se pasa `--open-pr owner/repo --base main`, compara primero el archivo local con la rama remota y usa la sesión de `gh` para abrir un PR borrador. La persona que elige el SHA o la versión de destino revisa el diff y valida compatibilidad antes de fusionar.

`omega notify` envía solo los conteos por severidad. Para Slack se usa `OMEGA_SLACK_WEBHOOK_URL`. Para Teams se usa `OMEGA_TEAMS_WEBHOOK_URL` de un flujo con webhook. Jira Cloud usa `OMEGA_JIRA_URL`, `OMEGA_JIRA_PROJECT`, `OMEGA_JIRA_EMAIL` y `OMEGA_JIRA_TOKEN`. GitHub requiere indicar el repositorio y tener una sesión de `gh` autorizada. [Slack](https://api.slack.com/messaging/webhooks) · [Teams](https://learn.microsoft.com/en-us/connectors/teams) · [Jira Cloud](https://developer.atlassian.com/cloud/jira/platform/rest/v3/)

La [extensión local de VS Code](../omega/cli/vscode/README.md) reutiliza el análisis offline. La auditoría de estación muestra Defender en tiempo real, protección contra alteraciones, firewall y UAC bajo la telemetría nativa de Windows. Los valores no disponibles quedan como **Sin verificar**. [Controles de Defender](https://learn.microsoft.com/powershell/module/defender/get-mpcomputerstatus) · [Perfiles de firewall](https://learn.microsoft.com/powershell/module/netsecurity/get-netfirewallprofile)
