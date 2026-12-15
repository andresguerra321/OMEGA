![OMEGA — Visualización de Marca](img/banner.png)

# Product — OMEGA v2.3.1

<!-- impeccable:product-schema 1 -->

## Platform

desktop (Tauri v2: Windows, macOS, Linux) + web (React 19 + Nginx)

## Users

Tres perfiles principales sobre una misma plataforma multi-tenant:
- **General (`GENERAL`):** personas y equipos expuestos a vigilancia comercial o riesgos digitales (periodistas, ejecutivos, ciudadanía y primera respuesta) que verifican la integridad de su equipo, teléfonos USB y enlaces sospechosos sin conocimientos técnicos previos.
- **Desarrollo (`DEVELOPER`):** equipos de ingeniería y DevSecOps que auditan repositorios, dependencias, Dockerfiles, workflows de GitHub Actions y configuraciones de agentes de IA/MCP con reportes SARIF 2.1.0 y CLI (`@omega-security/cli`).
- **Legal (`LEGAL`):** firmas jurídicas y áreas legales que analizan expedientes probatorios con citas exactas por página, abstención determinista, control de conflictos v2 + Muralla Ética, Matriz Hechos–Pruebas y dossiers verificables offline (`omega-dossier-v3`).

## Product Purpose

Detectar de forma preventiva y pasiva amenazas de spyware comercial (Pegasus, Predator, Candiru, NoviSpy, Triangulation) sobre el equipo local, dispositivos Android/iOS conectados por USB o copias guardadas, enlaces sospechosos y exposición pública, combinando un **Centro unificado de protección y análisis** en vivo con un **Copiloto investigador CTI con citas verificables**.

## Positioning

A diferencia de aplicaciones de chat genéricas o visores estáticos de indicadores, OMEGA unifica en una aplicación de escritorio nativa:
1. Auditoría real de solo lectura en RAM del equipo Windows/macOS (procesos, persistencia WMI `root\subscription`, sockets TCP salientes, Defender/Firewall/UAC/SmartScreen), sin modificar archivos personales ni persistir artefactos de riesgo.
2. Inspección USB directa (Android ADB con instalador portátil integrado y diagnóstico iOS/iPadOS incluyendo desbloqueo en memoria de respaldos encriptados) cruzada con motor YARA nativo (`yara-python`) y correlación temporal zero-day.
3. Contraste continuo contra feeds STIX 2.1, corpus técnico RAG híbrido (Citizen Lab, Amnesty Tech, Google TAG), verificador pasivo de enlaces con sandbox efímero y monitoreo OSINT con consentimiento explícito.

## Operating Context

- **Aplicación nativa de escritorio Tauri v2 + sensor residente Rust (`omega-sensor`)** y cliente web servido por Nginx (`127.0.0.1:5173`), conectados al **gateway transaccional Java 21 / Spring Boot 3.3.5 (`127.0.0.1:8080/api/v1/*`)**, el **worker forense FastAPI aislado en red privada (`omega-private`)** y **PostgreSQL 16 + pgvector (39 migraciones Flyway `V1`–`V39`)**. Soporta auto-orquestación local `SELF_HOSTED` y despliegue remoto `CLOUD_MANAGED` HTTPS *fail-closed*.
- **Vista inicial predeterminada:** Centro unificado de protección y análisis en vivo (estado del equipo local, conectividad USB Android/iOS, reglas YARA/STIX 2.1 activas, verificador rápido de enlaces y bitácora volátil de sesión).
- **Navegación espacial minimalista de aplicación (Negro · Blanco · Azul Rey):** Cabina oscura de estudio a pantalla completa (`SecurityPostureStage`, `#04070E` → `#080F1E`) con iluminación lateral en Azul Rey (`#1D4ED8` / `#2563EB`), escultura WebGL 3D interactiva con rotación `< 360° >` y conmutación entre las 4 superficies (`PC Windows`, `Celulares por USB`, `Escudo de enlaces`, `Base forense STIX 2.1`), barra superior segmentada en vidrio oscuro esmerilado (`SpatialNavPill`) con subrayado luminoso en Azul Rey, trío inferior de tarjetas de vidrio (`Equipo Local`, `Celulares USB`, `Escudo Web y STIX2` con verificación pasiva directa) y cajón lateral no destructivo del Copiloto, unificando todo el flujo en una sola atmósfera oscura cómoda a la vista y eliminando por completo divisiones 50/50 de blanco cegador, menús laterales genéricos y metáforas de mapas.
- **Idioma y nivel de detalle:** Español claro y comprensible por defecto en todos los flujos, con conmutador global y bloques técnicos expandibles (CVEs, firmas YARA, rutas WMI, hashes `SHA-256`, sockets) disponibles bajo demanda sin saturar al usuario no técnico.

## Capabilities and Constraints

- **Operación volátil en RAM (RNF4):** Todo análisis de volcados móviles, respaldos iOS encriptados (`Manifest.db` vía `:memory:`), enlaces en sandbox efímero y telemetría de PC se procesa en memoria RAM y se descarta tras emitir el resultado.
- **Consentimiento explícito (RNF8):** Ninguna auditoría OSINT o contramedida de endurecimiento DNS sobre dispositivo móvil se ejecuta sin confirmación explícita del usuario.
- **Cero falsos positivos operativos:** El recolector de PC Windows excluye su propio PID y distingue rutas ejecutables reales de argumentos de log legítimos de fabricantes.
- **Integridad de APIs y contratos existentes:** Se preservan todos los endpoints del gateway Java (`/api/v1/auth/*`, `/api/v1/expedientes/*`, `/api/v1/legal/*`, `/api/v1/repo/*`, `/api/v1/forensics/*`, `/api/v1/cti/*`, `/api/v1/osint/*`, `/api/v1/reports/*`), el puente autenticado HMAC hacia el worker forense FastAPI y los comandos nativos IPC de **Tauri v2**.

## Evidence on Hand

- Reportes CTI, STIX 2.1 y expedientes indexados en PostgreSQL 16 (`omega_rag`, `V1`–`V39`) con trazabilidad `SHA-256`.
- Telemetría viva de host recolectada por el sensor nativo Rust (`omega-sensor`), captura USB Android/iOS vía comandos Tauri v2, análisis estático de repositorios y dossiers verificables sin conexión (`omega verify-dossier`).

## Product Principles

- **Claridad humana primero, rigor forense a un clic:** El usuario no técnico entiende de inmediato si su equipo está seguro y qué hacer; el analista despliega CVEs, YARA, sockets y líneas temporales sin ruido visual.
- **Espacio de trabajo vivo, no páginas desconectadas:** Estado de sensores (PC, USB, CTI/YARA, API) siempre visible en el marco de la aplicación; los análisis activos no se destruyen al consultar al Copiloto desde el cajón lateral o cambiar de herramienta.
- **Instrumento físico digital, no página web SaaS:** Cada superficie transmite solidez operativa, respuesta táctil inmediata, jerarquía clara y cero ruido ornamental.
