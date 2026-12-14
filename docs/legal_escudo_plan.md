# OMEGA — Plan de Implementación: Rol Legal («Seguridad del Expediente» y «Seguridad del Despacho»)

- **Fecha:** 13 de diciembre de 2026
- **Rama de trabajo:** `feat/legal-escudo` (desde `develop`)
- **Nombres visibles en interfaz:** «Seguridad del Expediente» (`L1`) y «Seguridad del Despacho» (`L2`)
- **Bandera de módulo:** `seguridad_despacho` (propuesta `Q12` aprobada)
- **Lenguaje honesto obligatorio:** «sin señales detectadas con las reglas actuales; no garantiza ausencia de amenazas desconocidas» y cero promesas de valor probatorio jurisdiccional.

## Estado de implementación (`feat/legal-escudo`)

| Fase | Entrega | Estado |
|---|---|---|
| L1 | Panel de Seguridad del Expediente (`GET /api/v1/legal/expedientes/{id}/security-summary` + insignia y pestaña «Seguridad») | Implementada y verificada con pruebas unitarias y frontend. |
| L2 | Seguridad del Despacho (`POST /api/v1/legal/desk-security/inspect-file`, Q12, Zero-Retention RAM + rate-limit `DESK_SEC`) | Implementada y verificada con pruebas unitarias y frontend. |
| L3 | Cierre de la Ficha del Caso (`W1`: rechazo OWASP ASVS de caracteres de control, etapas sugeridas + texto libre, filtros paginados por parte/juzgado/proceso/etapa, auditoría solo nombres de campo) | Implementada y verificada con pruebas unitarias y frontend. |
| L4 | Conflictos v2 (`W2`: CRUD partes múltiples, muralla ética, constancias verificables sin término en claro, migración `V38`) y Dossier v3 (`omega-dossier-v3`) | Implementada y verificada con pruebas unitarias y migración `V38` con reversa. |
| L5 | Matriz Hechos-Pruebas (`F3`: migración `V39` con bloqueo optimista `version`, bloqueo de escritura para `CLIENT`, alertas orientativas, huecos) y `omega verify-dossier` | Implementada y verificada con pruebas Java, CLI (`verify-dossier`) y frontend. |

## Decisiones confirmadas

1. **Salida escalonada controlada por guards:**
   - `F0` (`C1`–`C8`) cerrada y auditada con `PASS`.
   - `L1` sale en `v2.3.0`; `L2` y `L3` en `v2.4.0`; `L4` y `L5` en `v2.5.0`.
   - Todo endpoint bajo `/api/v1/legal/**` está protegido por `LegalProfileAccessConfiguration` (`403` otros perfiles, `402` sin plan), `ExpedienteAuthorizationService` y controles OWASP ASVS (aislamiento por tenant `404`, validación contra caracteres de control, rate-limit `LegalQuotaService`, cero datos sensibles en auditoría).
2. **Coordinación de migraciones Flyway:**
   - Siguiente migración libre: `V38` en adelante, aditiva, con script de reversa y cobertura en `FlywayMigrationFromV29Test`.

## Fases del rol Legal

### L1 · Panel de Seguridad del Expediente (`v2.3.0`)
- **Backend:** `GET /api/v1/legal/expedientes/{id}/security-summary` (solo lectura, protegido por guard `LEGAL` y `ExpedienteAuthorizationService`).
- **Datos expuestos (cero texto documental, cero nombres de partes):**
  - Nivel de aislamiento (despacho + expediente), conteo de personas con acceso por `ExpedientePermissionLevel`, cobertura MFA de los miembros con acceso, modo de IA activo (local / externo), conteo de documentos sin consentimiento de IA, último hash SHA-256 del dossier exportado con fecha, y últimos eventos de auditoría del caso visibles solo para `ADMIN`.
- **Frontend:** Insignia sobria «Seguridad» en la cabecera del expediente y pestaña «Seguridad» bajo el sistema de diseño Anti-Slop de `AGENTS.md`.

### L2 · Seguridad del Despacho — Inspección efímera de adjuntos y enlaces (`v2.4.0`, Q12)
- **Backend:** `POST /api/v1/legal/desk-security/inspect-file` (detrás de bandera `seguridad_despacho`) + reutilización de verificación SSRF-safe de enlaces.
- **Zero-Retention 100% en RAM:** `PdfSecuritySanitizer`, `OfficeImageExtractor` y `ArchiveSecurityValidator`, sin crear filas en `documents` ni `document_chunks` y sin enviar contenido a IA externa; purga en `finally`.
- **Salida y auditoría:** formato real por firma binaria, detección de macros/JavaScript/Launch/XXE/enlaces externos, SHA-256, veredicto `CLEAN_RULES` / `SUSPICIOUS` / `BLOCKED` con texto honesto obligatorio, y evento `DESK_SECURITY_CHECK_EXECUTED` registrando solo tipo, veredicto y hash (nunca URL ni nombre de archivo).
- **Frontend:** Vista «Seguridad del Despacho» con carga efímera de adjunto y verificador de enlaces.

### L3 · Cierre de la Ficha del Caso (`W1`, `v2.4.0`)
- Rechazo de caracteres de control (OWASP ASVS) en DTOs legales.
- Etapas sugeridas configurables por tipo de proceso con opción de texto libre.
- Filtros paginados en listado de expedientes (`processType`, `caseStage`, `courtName`, `status`) y búsqueda por parte sobre `legal_case_parties.normalized_name`.
- Auditoría de edición registrando solo los nombres de campos modificados (sin valores).

### L4 · Conflictos v2 (`W2`) y Dossier v3 (`W9`) (`v2.5.0`)
- CRUD de partes adicionales (`CLIENT`, `COUNTERPARTY`, `OTHER`) por expediente.
- Constancia consultable/descargable de verificación de conflicto (quién, cuándo, conteos; sin término buscado en claro) y opción de muralla ética por espacio.
- Esquema `omega-dossier-v3` en JSON y PDF incluyendo partes múltiples y constancias de conflicto.

### L5 · Matriz Hechos-Pruebas (`F3`) y `omega verify-dossier` (`v2.5.0`)
- Tablas `legal_facts`, `legal_evidence`, `legal_fact_evidence` con `(tenant_id, expediente_id)` y `version` (bloqueo optimista).
- CRUD con bloqueo de escritura/operaciones medidas para rol `CLIENT`.
- Alertas orientativas de autenticidad por tipo de prueba, vista de huecos (hechos sin prueba / pruebas sin hecho), sugerencia opcional con cita obligatoria, exportación al dossier y comando CLI `omega verify-dossier`.
