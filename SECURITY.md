# Política de Seguridad — OMEGA

OMEGA es una plataforma defensiva de seguridad con enfoque **Zero-Retention**. Tomamos con máxima prioridad cualquier vulnerabilidad reportada en el núcleo Java, el worker forense Python, el sensor nativo Rust, el cliente de escritorio Tauri v2, la CLI o la cadena de suministro CI/CD.

## Versiones con soporte de seguridad

| Versión | Soporte de seguridad |
| :--- | :---: |
| **`2.3.x`** | Activo |
| `< 2.3.0` | Sin soporte (actualizar a la última `2.3.x`) |

## Cómo reportar una vulnerabilidad

**No abras un Issue público** para vulnerabilidades de seguridad.

1. Utiliza el canal privado de **GitHub Security Advisories** del repositorio:
   `https://github.com/andresguerra321/OMEGA/security/advisories/new`
2. Incluye, en la medida de lo posible:
   - Componente afectado (`backend-java`, `forensic-worker`, `frontend`, `src-tauri`, `sensor-rust`, `cli` o CI/CD).
   - Versión o commit exacto.
   - Pasos reproducibles mínimos o prueba de concepto no destructiva.
   - Impacto estimado (aislamiento multi-tenant, XSS/CSRF, SSRF, fuga de secretos, integridad de dossiers, etc.).

### Tiempos objetivo de respuesta
- **Acuse de recibo:** dentro de 48 horas hábiles.
- **Triaje e impacto inicial:** dentro de 5 días hábiles.
- **Corrección y divulgación coordinada:** según severidad (Crítica/Alta con prioridad inmediata).

## Verificación de artefactos oficiales

Todos los releases oficiales (`v2.3.x`) publican:
- `SHA256SUMS.txt` — hashes SHA-256 de los instaladores de Windows, macOS y Linux.
- `SHA256SUMS.txt.sig` + `RELEASE_SIGNING_PUBLIC_KEY.pem` — firma criptográfica separada Ed25519.
- Atestación de procedencia **SLSA v1 / Sigstore** verificable con GitHub CLI:

```powershell
gh attestation verify OMEGA.Security_2.3.1_x64-setup.exe --repo andresguerra321/OMEGA
```

## Alcance defensivo

OMEGA es estrictamente defensivo. Las consultas y análisis no ejecutan payloads ofensivos y todo resultado limpio se informa como *«sin señales detectadas con las reglas actuales»*.
