![OMEGA v2.3.1 — Visualización de Marca](docs/assets/omega-v2-release-banner.jpg)

# OMEGA v2.3.1 — Plataforma Defensiva de Seguridad, Código y Evidencia Verificable

Plataforma defensiva multi-perfil (**General**, **Developer** y **Legal**) con política estricta de **Zero-Retention** sobre archivos originales, trazabilidad verificable por citas exactas y sello criptográfico `SHA-256`, verificación forense de dispositivos y enlaces en memoria volátil, sensor nativo en **Rust** (`omega-sensor`) y cliente de escritorio nativo **Tauri v2**.

> **Novedades en v2.3.1:** Cliente nativo **Tauri v2** (Windows `.exe`/`.msi`, macOS `.dmg`, Linux `.deb`/`.AppImage`) con enrutamiento `CLOUD_MANAGED` *fail-closed* y auto-orquestación Docker `SELF_HOSTED`; esquema PostgreSQL gestionado por **39 migraciones Flyway (`V1`–`V39`)**; perfiles especializados **Developer** (OWASP Top 10:2021, Agent/MCP Guard, PR Dependency Delta, CLI `@omega-security/cli`, demo en 1 clic) y **Legal** (Desk Security en RAM, Conflictos v2 + Muralla Ética + constancias SHA-256, Matriz Hechos–Pruebas, Dossier v3 verificable offline); motor de IA **BYOK** (Groq, Ollama soberano local, Gemini, OpenRouter, OmniRoute u OpenAI opcional) y custodia S3 opcional con MinIO (`omega-vault`).

---

## 1. Organización del Proyecto

```text
omega/
├── docker-compose.yml               # Orquestación endurecida (postgres, forensic-worker, backend-java, frontend y perfil opcional omniroute)
├── .env.example                     # Plantilla de variables (Postgres, JWT, INTERNAL_SERVICE_TOKEN, Groq/Ollama/BYOK, MinIO, CTI)
├── .gitignore                       # Exclusiones de secretos (.env), binarios, dist/ y target/
├── backend-java/                    # Núcleo transaccional, RAG Zero-Retention, CTI STIX 2.1 y seguridad (Java 21 + Spring Boot 3.3.5)
│   ├── Dockerfile                   # Multi-stage Maven (Java 21) + JRE 21 non-root + Tesseract OCR (eng/spa)
│   ├── pom.xml                      # Spring Security, JPA, Hibernate Vector, Flyway, JWT (jjwt), PDFBox, Tess4J
│   ├── README.md                    # Documentación técnica del núcleo Java Zero-Retention
│   └── src/main/
│       ├── java/com/omega/platform/
│       │   ├── config/              # OmegaProperties, RestClientConfig y configuración asíncrona
│       │   ├── domain/              # Entidades JPA multi-tenant, auditoría y catálogo CTI
│       │   ├── repository/          # Repositorios JPA por tenant_id y búsqueda híbrida vector+tsvector
│       │   ├── security/            # JWT HS256, TenantContext, RBAC (ADMIN/ANALYST/CLIENT), anti-IDOR ACL
│       │   ├── service/             # AuthService, ExpedienteService y AuditLogService (cadena SHA-256)
│       │   ├── ingest/              # Pipeline Zero-Retention (PDFBox AST, SHA-256 en RAM, Tess4J OCR, chunking)
│       │   ├── cti/                 # StixCatalogService (bootstrap/ingesta STIX 2.1)
│       │   ├── rag/                 # EmbeddingProvider (BYOK: Groq, Ollama soberano, OpenAI, OmniRoute, Custom), RagAnswerGenerator y HybridRagQueryService
│       │   ├── integration/forensic/# ArchiveSecurityValidator y ForensicBridgeService hacia omega/api/
│       │   └── web/                 # API REST /api/v1/* (auth, expedientes, documents, query, cti, forensics, audit-logs)
│       └── resources/db/migration/
│           └── V1..V39__*.sql       # 39 migraciones Flyway en omega_rag (pgvector HNSW, auditoría SHA-256, STIX 2.1, multi-perfil, SaaS/créditos, Developer D1–D7, Legal L1–L5)
├── api/                             # Worker forense stateless en FastAPI (aislado en red omega-private)
│   ├── Dockerfile                   # Python 3.11 no-root (UID 10002) + yara-python + iphone-backup-decrypt
│   ├── main.py                      # API forense interna protegida por middleware X-Internal-Service-Token
│   ├── schemas.py                   # Contratos tipados (Pydantic v2)
│   ├── cti_db.py                    # Consultas compartidas al catálogo CTI en PostgreSQL
│   ├── forensic_engine.py           # Motor base de correlación forense sobre artefactos
│   ├── deep_forensics.py            # Inspección profunda en RAM de artefactos móviles y dumps MVT
│   ├── behavioral_forensics.py      # Heurísticas de anomalías conductuales
│   ├── yara_engine.py               # Escaneo YARA sobre IOCs y volcados
│   ├── ios_backup_crypto.py         # Desbloqueo en memoria (:memory:) de respaldos iOS cifrados
│   ├── temporal_correlator.py       # Correlación temporal zero-day / eventos
│   ├── triage_orchestrator.py       # Pipeline de triage forense paralelo
│   ├── host_forensics.py            # Inspección forense de artefactos de host
│   ├── link_verifier.py             # Verificación pasiva de enlaces sospechosos
│   └── detection_engineering.py     # Exportación de reglas YARA y scripts MVT por campaña
├── corpus_mvp/                      # Corpus técnico seed indexado (PDFs públicos, STIX 2.1, muestras MVT)
├── db/
│   └── init.sql                     # Esquema público CTI (reports, campaigns, cves, iocs, osint_assets)
├── docs/                            # Documentación académica para sustentación
│   ├── matriz_trazabilidad.md       # Matriz RF1–RF8 y RNF1–RNF8
│   ├── declaracion_etica.md         # Declaración de alcance defensivo y salvaguardas (RNF7/RNF8)
│   └── guion_demo.md                # Guión de demostración en vivo (5 minutos)
├── frontend/                        # Cliente Web & Desktop (React 19 + Vite 8 + Tailwind v4 + Three.js + Tauri v2)
│   ├── Dockerfile                   # Multi-stage Node 22-alpine + Nginx unprivileged
│   ├── nginx.conf                   # Proxy /api/ -> http://backend-java:8080/api/ (gateway único)
│   ├── src-tauri/                   # App nativa de escritorio Tauri v2 + Sensor Rust sidecar (omega-sensor)
│   └── src/
│       ├── App.jsx                  # Navegación espacial, estado global y conmutador Simple | Técnico
│       ├── components/              # SecurityPostureStage, SecurityCenterpiece3D, OmegaShaderOrb,
│       │                            # SpatialNavPill, ChatWorkspace, CopilotDrawer, ChatAtmosphere, etc.
│       └── lib/api.js               # Cliente HTTP unificado Web + Tauri v2
└── rag_engine/                      # Ingesta Python del corpus público y suite de evaluación RAGAS
    ├── ingest.py / normalize_meta.py / ingest_iocs.py / verify_mvt.py
    └── eval/                        # Benchmark RAGAS (eval_dataset.json, run_benchmark.py, eval_report.md)
```

---

## 2. Arquitectura y Stack Tecnológico

OMEGA opera mediante **3 contenedores endurecidos** segregados en dos redes (`omega-public` y `omega-private` con `internal: true`):

| Servicio Docker (`compose`) | Contenedor | Redes / Puertos | Responsabilidad |
| :--- | :--- | :--- | :--- |
| **`backend-java`** (Java 21 / Spring Boot 3.3.5) | `omega_backend_java` | `omega-public` (`:8080`) + `omega-private` | Núcleo transaccional, JWT stateless (`HS256`), aislamiento multi-tenant, RBAC, ACL por expediente, ingesta PDF Zero-Retention en `tmpfs` `/tmp/omega_ingest` (`512m`, `noexec,nosuid,nodev`), OCR Tess4J, RAG híbrido HNSW+tsvector, STIX 2.1, cadena SHA-256 `audit_logs` y puente autenticado hacia el worker forense. |
| **`forensic-worker`** (FastAPI / Python 3.11) | `omega_forensic_worker` | Solo `omega-private` (*sin puertos públicos*) | Microservicio forense stateless en RAM (triage paralelo MVT, YARA, iOS crypto `:memory:`, correlación temporal y verificación pasiva de enlaces). Rechaza peticiones sin `X-Internal-Service-Token` válido. |
| **`postgres`** (`pgvector/pgvector:pg16`) | `omega_postgres` | Solo `omega-private` (*sin puertos públicos*) | Persistencia aislada en esquema `omega_rag` gestionado por **39 migraciones Flyway (`V1`–`V39`)**. |

### Estado del Núcleo Java (`omega/backend-java`)

* **Arquitectura Zero-Retention completa:** validación estructural PDFBox (bloqueo de `/JavaScript`, `/Launch`, `/AA`, `/OpenAction`), SHA-256 en streaming, procesamiento `@Async` sobre `tmpfs`, borrado físico garantizado en `finally` (`temp_deleted_at`), búsqueda híbrida RRF (`pgvector` + `tsvector`), detección de drift de embeddings (`REINDEX_REQUIRED`), ingesta STIX 2.1 (`campaigns` / `ioc_indicators`) y validación anti-Zip-Slip / anti-Bomba-ZIP (detalle en [omega/backend-java/README.md](omega/backend-java/README.md)).

---

## 3. Matriz de Requerimientos y Cumplimiento

| ID | Requerimiento | Implementación Técnica | Estado |
| :--- | :--- | :--- | :---: |
| **RF1** | Ingesta de PDFs y metadatos | `rag_engine/ingest.py` (PyMuPDF) + `normalize_meta.py` (corpus seed) | ✅ Cumplido |
| **RF2** | Normalización relacional | PostgreSQL 16 (`db/init.sql` en `public` y Flyway `V1` en `omega_rag`) | ✅ Cumplido |
| **RF3** | Embeddings vectoriales | `paraphrase-multilingual-mpnet-base-v2` (768d) y esquema HNSW 1536d en `omega_rag` | ✅ Cumplido |
| **RF4** | Consultas RAG con citas | `run_rag_query` con citas explícitas `[Reporte, Pág. X]` | ✅ Cumplido |
| **RF5** | Cruce forense MVT / IOCs | Feeds STIX 2.1 + YARA + correlación temporal + iOS backup en RAM | ✅ Cumplido |
| **RF6** | Explorador de campañas | Vista interactiva con CVEs, actores, sectores e indicadores por campaña | ✅ Cumplido |
| **RF7** | Trazabilidad inmutable | Hash SHA-256 (`sha256_hash` en `omega_rag.documents` y `file_hash` en `reports`) | ✅ Cumplido |
| **RF8** | OSINT pasivo con consentimiento | `crt.sh` + Cloudflare DNS DoH (`SPF`/`DMARC`) condicionado por BD | ✅ Cumplido |
| **RNF1** | Precisión sin alucinación | Temperatura 0.0 + regla estricta de abstención + benchmark RAGAS | ✅ Cumplido |
| **RNF2** | Divulgación progresiva | Cabina clara + detalles técnicos expandibles + `CitationDrawer` / `CopilotDrawer` | ✅ Cumplido |
| **RNF3** | Latencia interactiva | Latencia media neta de **1.22s** (máx. 1.646s) en el benchmark comparativo | ✅ Cumplido |
| **RNF4** | Privacidad y Zero-Retention | Análisis volátil en RAM (`del raw_bytes`, SQLite `:memory:`) y `tmpfs` `/tmp/omega_ingest` en `backend-java` | ✅ Cumplido |
| **RNF6** | Arquitectura modular desacoplada | 3 servicios aislados en redes `omega-public` + `omega-private` (`postgres`, `forensic-worker`, `backend-java`) | ✅ Cumplido |
| **RNF7** | Enfoque 100% defensivo | Ausencia total de exploits, payloads o capacidades ofensivas | ✅ Cumplido |
| **RNF8** | Salvaguarda ética OSINT | `CHECK (explicit_consent = TRUE)` en PostgreSQL y validación API/UI | ✅ Cumplido |

---

## 4. Resultados de Evaluación Cuantitativa (Objetivo 6)

Estudio comparativo de ablación realizado mediante **RAGAS** sobre `10` casos (`7` consultas in-domain CTI muestreadas estratificadamente + `3` preguntas trampa de abstención RNF1), utilizando `openai/gpt-oss-120b` (`temperature=0.0`, `top_k=3`) como generador y `openai/gpt-oss-20b` (`max_tokens=2048`) como juez sobre páginas reconstruidas completas sin truncar (detalle en [eval_report.md](omega/rag_engine/eval/eval_report.md) y [ablation_report_v1.md](omega/rag_engine/eval/ablation_report_v1.md)):

| Dimensión | Métrica | Baseline MVP | Omega V1.0 (Híbrido RRF) | Requerimiento |
| :--- | :--- | :---: | :---: | :--- |
| **Fidelidad Documental** | RAGAS Faithfulness (0–1) | 0.2036 (7/7) | **0.6** (5/7 válidas, +0.3964) | RNF1, Objetivo 3 |
| **Relevancia de Respuesta** | RAGAS Answer Relevancy (0–1) | 0.2356 (7/7) | **0.6082** (7/7 válidas, +0.3726) | RF4, Objetivo 6 |
| **Precisión de Contexto** | RAGAS Context Precision (0–1) | 0.2143 (7/7) | **0.7** (5/7 válidas, +0.4857) | RF3, Objetivo 2 |
| **Recuperación Top-K** | Hit@3 / Hit@5 / MRR@5 | 28.6% / 28.6% / 0.2143 | **85.7% / 85.7% / 0.7857** | RF3, Objetivo 2 |
| **Trazabilidad Estricta** | Formato de citas inline `[#]` | 28.6% (2/7) | **85.7%** (6/7) | RNF1 |
| **Control Anti-Alucinación** | Tasa de abstención fuera de corpus | 100.0% (3/3) | **100.0%** (3/3) | RNF1 |
| **Rendimiento Interactivo (Neto)** | Latencia media sin backoff 429 | 1.188s | **1.22s** (máx. 1.646s) | RNF3 |

> **Nota metodológica:** Tras reconstruir cada página PDF completa en `(report_id, page_number)`, normalizar citas Unicode `【#】 -> [#]` y expandir `to_tsquery` bilingüe con frases CVE exactas, se eliminó el bug histórico de `Faithfulness = 0.0` (causado por sub-chunks aislados, prefijos `-YYYY` en `pg_catalog.simple` y truncamiento en el arnés). En los lotes `6–7` de `Omega V1.0`, el juez gratuito `openai/gpt-oss-20b` alcanzó su límite diario de `200,000` TPD en Groq, dejando `5/7` muestras válidas para Faithfulness/Context Precision y `7/7` en Answer Relevancy.

---

## 5. Puesta en Marcha Rápida

### Ejecución directa en escritorio (Tauri v2)
Para usar la aplicación nativa de escritorio directamente sin ejecutar Vite manualmente:
1. Tener [Docker Desktop](https://www.docker.com/) iniciado en modo `SELF_HOSTED` (OMEGA orquesta automáticamente los contenedores la primera vez) o configurar `OMEGA_BACKEND_URL=https://...` para `CLOUD_MANAGED`.
2. Descargar desde **[GitHub Releases (`v2.3.1`)](https://github.com/andresguerra321/OMEGA/releases/tag/v2.3.1)** o compilar localmente en `omega/frontend/src-tauri/target/release/bundle/`:
   * **Windows:** `OMEGA.Security_2.3.1_x64-setup.exe` (NSIS) o `OMEGA.Security_2.3.1_x64_es-ES.msi` (MSI)
   * **macOS (Apple Silicon):** `OMEGA.Security_2.3.1_aarch64.dmg`
   * **Linux:** `OMEGA.Security_2.3.1_amd64.deb` o `OMEGA.Security_2.3.1_amd64.AppImage`
   * Verificar `SHA256SUMS.txt`, firma `SHA256SUMS.txt.sig` y procedencia SLSA con `gh attestation verify` (ver [SECURITY.md](SECURITY.md)).
3. En la pantalla de acceso haz clic en **Crear cuenta** para registrar tu usuario administrador inicial y su organización (`Espacio personal` incluido; contraseña mínima de `12` caracteres), o inicia sesión si ya tienes cuenta. *(El antiguo acceso demo con credenciales fijas fue retirado por endurecimiento de seguridad).*

### Docker Compose (modo servidor / desarrollo)

### Requisitos previos
* [Docker Desktop](https://www.docker.com/) activo con soporte Linux containers / Compose v2.
* Un proveedor de IA **BYOK** configurado en `omega/.env` o desde **Ajustes → Motor de IA** (por ejemplo **Groq**, **Ollama soberano local** sin API key, **OmniRoute**, **Gemini**, **OpenRouter** u **OpenAI** opcional).

### Pasos de ejecución
1. **Configurar variables de entorno:**
   ```powershell
   copy omega\.env.example omega\.env
   ```
   Edita `omega/.env` definiendo credenciales únicas (Compose exige `POSTGRES_PASSWORD`, `OMEGA_JWT_SECRET` e `INTERNAL_SERVICE_TOKEN` sin valores por defecto inseguros), tu proveedor de IA y almacenamiento opcional (`noop` por defecto para Zero-Retention, o `minio`):
   ```env
   POSTGRES_USER=omega_admin
   POSTGRES_PASSWORD=reemplazar_por_password_seguro
   POSTGRES_DB=omega_cti
   OMEGA_JWT_SECRET=reemplazar_por_secreto_criptografico_minimo_32_bytes
   INTERNAL_SERVICE_TOKEN=reemplazar_por_token_interno_aleatorio_32_bytes
   GROQ_API_KEY=gsk_tu_clave_aqui
   GROQ_MODEL=openai/gpt-oss-120b
   OMEGA_STORAGE_PROVIDER=noop
   ```
   Revisa [omega/.env.example](omega/.env.example) para opciones de Ollama local (`CUSTOM_LLM_*`), MinIO (`OMEGA_MINIO_*`), SMTP, GitHub App, Google OIDC y Mercado Pago.

2. **Construir y levantar el ecosistema endurecido:**
   ```powershell
   cd omega
   docker compose up -d --build
   ```

3. **Puntos de acceso y aislamiento:**
   * **Interfaz Web (`frontend`):** [http://127.0.0.1:5173](http://127.0.0.1:5173) (vinculado a `127.0.0.1` por defecto; configurable con `FRONTEND_BIND_HOST`).
   * **API Principal Backend Java (`backend-java`):** [http://127.0.0.1:8080/actuator/health](http://127.0.0.1:8080/actuator/health) (`/api/v1/auth/*`, `/api/v1/expedientes/*`, `/api/v1/legal/*`, `/api/v1/repo/*`, `/api/v1/forensics/*`, `/api/v1/cti/*`, `/api/v1/audit-logs/*`).
   * **Worker Forense (`forensic-worker`):** aislado exclusivamente en `omega-private` (`internal: true`, `http://forensic-worker:8000`, sin puertos hacia el host y autenticado mediante `X-Internal-Service-Token`).
   * **PostgreSQL 16 + `pgvector`:** aislado exclusivamente en `omega-private` (`postgres:5432`, sin exposición pública).

Para ejecutar el cliente frontend o la aplicación de escritorio **Tauri v2** en desarrollo local, revisa [omega/frontend/README.md](omega/frontend/README.md).

---

## 6. Documentación Adicional

* [Arquitectura y estado del Backend Java (`omega/backend-java`)](omega/backend-java/README.md)
* [Especificación de producto (`PRODUCT.md`)](PRODUCT.md)
* [Guía del cliente Frontend y Tauri v2 (`omega/frontend/README.md`)](omega/frontend/README.md)
* [Registro de cambios (`CHANGELOG.md`)](CHANGELOG.md)
* [Política de seguridad y reporte de vulnerabilidades (`SECURITY.md`)](SECURITY.md)
* [Licencia (`LICENSE`)](LICENSE)
* **Documentación académica (`omega/docs/`):**
  * [Matriz de Trazabilidad Técnica (RF1–RF8 / RNF1–RNF8)](omega/docs/matriz_trazabilidad.md)
  * [Declaración de Blindaje Ético y Salvaguardas](omega/docs/declaracion_etica.md)
  * [Guión de Demostración en Vivo en 5 Minutos](omega/docs/guion_demo.md)
