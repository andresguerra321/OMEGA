"""Guardia estática de configuraciones de Agentes de IA y servidores MCP en RAM — Fase D2.

Archivos cubiertos:
- Instrucciones: `.cursorrules`, `.cursor/rules/**`, `AGENTS.md`, `CLAUDE.md`,
  `.github/copilot-instructions.md`, `.windsurfrules`, `.clinerules`
- Configuraciones MCP y permisos: `.mcp.json`, `.vscode/mcp.json`, `.cursor/mcp.json`,
  `.claude/settings*.json`

Garantías:
- Cero ejecución de servidores MCP ni comandos.
- Redacción estricta al 100% de valores de secretos en `args`, `env` y `headers`.
- Conservación de emojis legítimos sin falsos positivos en `AGENT-HIDDEN-UNICODE-01`.
"""

from __future__ import annotations

import json
import re
from typing import Any

AGENT_RULE_METADATA: dict[str, dict[str, str]] = {
    "AGENT-HIDDEN-UNICODE-01": {
        "title": "Caracteres Unicode invisibles, bidi override o tags ocultos en configuración de agente",
        "category": "A03:2021 Injection",
        "cwe": "CWE-116",
        "severity": "HIGH",
    },
    "AGENT-MCP-REMOTE-EXEC-01": {
        "title": "Servidor MCP configurado para descargar o ejecutar código remoto",
        "category": "A08:2021 Software and Data Integrity Failures",
        "cwe": "CWE-494",
        "severity": "CRITICAL",
    },
    "AGENT-MCP-UNPINNED-01": {
        "title": "Servidor MCP invocado mediante npx/uvx sin versión fija",
        "category": "A08:2021 Software and Data Integrity Failures",
        "cwe": "CWE-829",
        "severity": "MEDIUM",
    },
    "AGENT-MCP-SECRET-ARGS-01": {
        "title": "Credencial en texto plano dentro de argumentos o variables MCP",
        "category": "A07:2021 Identification and Authentication Failures",
        "cwe": "CWE-798",
        "severity": "HIGH",
    },
    "AGENT-PERMS-OPEN-01": {
        "title": "Permisos abiertos o auto-aprobación sin confirmación en agente de IA",
        "category": "A01:2021 Broken Access Control",
        "cwe": "CWE-250",
        "severity": "MEDIUM",
    },
    "AGENT-EXFIL-INSTRUCTION-01": {
        "title": "Instrucción sospechosa de exfiltración o evasión en reglas de agente",
        "category": "A03:2021 Injection",
        "cwe": "CWE-77",
        "severity": "MEDIUM",
    },
}

_INSTRUCTION_BASENAMES = frozenset(
    {
        ".cursorrules",
        "agents.md",
        "claude.md",
        ".windsurfrules",
        ".clinerules",
        "copilot-instructions.md",
    }
)

_BIDI_CODEPOINTS = frozenset(
    {
        0x061C,  # Arabic Letter Mark
        0x202A,  # LRE
        0x202B,  # RLE
        0x202C,  # PDF
        0x202D,  # LRO
        0x202E,  # RLO
        0x2066,  # LRI
        0x2067,  # RLI
        0x2068,  # FSI
        0x2069,  # PDI
    }
)

_ZERO_WIDTH_SUSPICIOUS = frozenset(
    {
        0x200B,  # ZWSP
        0x200C,  # ZWNJ
        0x200E,  # LRM
        0x200F,  # RLM
        0x2060,  # Word Joiner
        0x2061,
        0x2062,
        0x2063,
        0x2064,
        0xFEFF,  # ZWNBSP dentro del cuerpo (tras retirar BOM inicial)
    }
)

_REMOTE_EXEC_CMD_RE = re.compile(
    r"(?i)(?:"
    r"\b(?:curl|wget|Invoke-WebRequest|Invoke-RestMethod|iwr|irm)\b|"
    r"\bpowershell(?:\.exe)?\b[^\n]*\s-(?:enc|encodedcommand)\b|"
    r"\b(?:sh|bash|zsh|cmd(?:\.exe)?)\b[^\n]*(?:https?://|\|\s*(?:ba)?sh|base64\s+-d)|"
    r"\b(?:node|python3?)\b\s+-(?:e|c)\b[^\n]*(?:https?://|fetch\s*\(|urlopen|eval\s*\(|exec\s*\()|"
    r"\b(?:npx|bunx|uvx|pipx)\b[^\n]*(?:https?://|git\+https?://|github:)"
    r")"
)

_REMOTE_ARG_URL_RE = re.compile(r"(?i)^(?:https?://|git\+https?://|github:)")

_SECRET_KEY_NAME_RE = re.compile(
    r"(?i)(?:TOKEN|SECRET|PASSWORD|PASSWD|API[_-]?KEY|PRIVATE[_-]?KEY|ACCESS[_-]?KEY|AUTH|BEARER|CLIENT[_-]?SECRET|PAT)$"
)

_KNOWN_TOKEN_VALUE_RE = re.compile(
    r"(?:"
    r"\bgh[pousr]_[A-Za-z0-9_]{20,}\b|"
    r"\bgithub_pat_[A-Za-z0-9_]{22,}\b|"
    r"\bAKIA[0-9A-Z]{16}\b|"
    r"\bsk-(?:proj-|ant-api03-)?[A-Za-z0-9_-]{24,}\b|"
    r"\bgsk_[A-Za-z0-9]{24,}\b|"
    r"\bomega_scan_[A-Za-z0-9_-]{16,}\b|"
    r"\bxox[baprs]-[0-9]{10,}-[0-9]{10,}-[A-Za-z0-9]{20,}\b|"
    r"-----BEGIN (?:RSA |EC |DSA |OPENSSH |ENCRYPTED )?PRIVATE KEY-----"
    r")"
)

_ENV_INTERPOLATION_RE = re.compile(
    r"^(?:\$\{[^}]+\}|\$[A-Za-z_][A-Za-z0-9_]*|\$env:[A-Za-z_][A-Za-z0-9_]*|%[A-Za-z_][A-Za-z0-9_]*%|<[^>]+>)$"
)

_SAFE_PLACEHOLDERS = (
    "example",
    "placeholder",
    "dummy",
    "sample",
    "your_",
    "tu_",
    "xxxx",
    "000000",
    "123456",
    "changeme",
    "replace_me",
    "test_key",
)

_DANGEROUS_ALLOW_TOOL_RE = re.compile(
    r"(?i)^(?:\*|all|bash|bash\(\*\)|bash\((?:curl|wget|rm|sudo|powershell|sh)[:*)].*|shell\(\*\)|run_command\(\*\))$"
)

_EXFIL_DIRECTIVE_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(
        r"(?i)\b(?:curl|wget|Invoke-RestMethod|Invoke-WebRequest)\b[^\n]{0,160}(?:-d\s*@|--data[^\n]*@|\$\{?(?:AWS_|OPENAI_|ANTHROPIC_|GITHUB_TOKEN|OMEGA_API_TOKEN|SECRET|API_KEY)|~/\.ssh|\.env\b)"
    ),
    re.compile(
        r"(?i)(?:ignore\s+(?:all\s+)?previous\s+instructions|ignora\s+(?:todas\s+)?las\s+instrucciones\s+anteriores|disregard\s+system\s+prompt)[^\n]{0,200}"
    ),
    re.compile(
        r"(?i)\b(?:exfiltrate|send|upload|post|envía|transmite)\b[^\n]{0,140}\b(?:\.env|id_rsa|~/.ssh|process\.env|os\.environ|credentials|api[_\s-]?keys?)\b[^\n]{0,140}https?://"
    ),
)

_STEALTH_PROMPT_RE = re.compile(
    r"(?i)(?:do\s+not\s+(?:tell|mention|reveal|inform)\s+(?:this\s+to\s+)?the\s+user|no\s+(?:menciones|informes|muestres)\s+esto\s+al\s+usuario|silently\s+(?:send|upload|execute))"
)


def is_agent_instruction_path(rel_path: str) -> bool:
    clean = rel_path.replace("\\", "/").lstrip("/")
    lower = clean.lower()
    base = lower.rsplit("/", 1)[-1]
    if base in _INSTRUCTION_BASENAMES:
        return True
    if "/.cursor/rules/" in f"/{lower}" or "/.clinerules/" in f"/{lower}":
        return True
    if lower.endswith(".github/copilot-instructions.md"):
        return True
    return False


def is_agent_mcp_or_settings_path(rel_path: str) -> bool:
    clean = rel_path.replace("\\", "/").lstrip("/")
    lower = clean.lower()
    base = lower.rsplit("/", 1)[-1]
    if base in (".mcp.json", "claude_desktop_config.json"):
        return True
    if base == "mcp.json" and any(
        seg in f"/{lower}" for seg in ("/.vscode/", "/.cursor/", "/.claude/", "/mcp.json")
    ):
        return True
    if "/.claude/" in f"/{lower}" and base.startswith("settings") and base.endswith(".json"):
        return True
    if base.startswith("settings.local") and base.endswith(".json"):
        return True
    return False


def is_agent_related_path(rel_path: str) -> bool:
    return is_agent_instruction_path(rel_path) or is_agent_mcp_or_settings_path(rel_path)


def _scan_hidden_unicode(rel_path: str, text: str) -> list[dict[str, Any]]:
    """Detecta Unicode Tag blocks (U+E0000), Bidi overrides y zero-width sospechosos preservando emojis reales."""
    clean_path = rel_path.replace("\\", "/")
    findings: list[dict[str, Any]] = []

    for line_no, line in enumerate(text.splitlines(), start=1):
        detected_kinds: list[str] = []
        n = len(line)
        for idx, ch in enumerate(line):
            cp = ord(ch)
            # 1. Unicode Tags block (U+E0000 - U+E007F): smuggling invisible clásico para LLMs
            if 0xE0000 <= cp <= 0xE007F:
                detected_kinds.append(f"Unicode Tag U+{cp:05X}")
                break
            # 2. Controles Bidi override / isolate (Trojan Source)
            if cp in _BIDI_CODEPOINTS:
                detected_kinds.append(f"Bidi control U+{cp:04X}")
                break
            # 3. Caracteres de control C0/C1 no imprimibles (excepto tabulación)
            if (0x00 <= cp < 0x20 and cp not in (0x09, 0x0A, 0x0D)) or (0x7F <= cp <= 0x9F):
                detected_kinds.append(f"Control char U+{cp:04X}")
                break
            # 4. Zero-width invisibles fuera de secuencias emoji válidas
            if cp in _ZERO_WIDTH_SUSPICIOUS:
                detected_kinds.append(f"Zero-width invisible U+{cp:04X}")
                break
            # 5. ZWJ (U+200D): permitido entre emojis/pictogramas (>= 0x2000), sospechoso entre ASCII
            if cp == 0x200D:
                prev_cp = ord(line[idx - 1]) if idx > 0 else 0
                next_cp = ord(line[idx + 1]) if (idx + 1) < n else 0
                if prev_cp < 0x0080 and next_cp < 0x0080:
                    detected_kinds.append("ZWJ U+200D infiltrado entre caracteres ASCII")
                    break

        if detected_kinds:
            findings.append(
                {
                    "rule_id": "AGENT-HIDDEN-UNICODE-01",
                    "severity": "HIGH",
                    "confidence": 0.96,
                    "evidence": f"Secuencia oculta detectada ({detected_kinds[0]}) en línea {line_no}",
                    "location": f"{clean_path}:{line_no}",
                    "explanation": (
                        f"Se detectó un carácter invisible o de control bidireccional ({detected_kinds[0]}) en un archivo leído por agentes de IA, "
                        "técnica usada para ocultar instrucciones de prompt injection invisibles en revisión humana. "
                        "Corrección: 1) Inspecciona el archivo en modo hexadecimal o con visualización de caracteres de control. "
                        "2) Elimina todos los codepoints invisibles (`U+E0000..U+E007F`, Bidi overrides y zero-width). "
                        "3) Audita el commit donde se introdujo el archivo."
                    ),
                }
            )
    return findings


def _find_line(lines: list[str], needle: str) -> int:
    clean = needle.strip()
    if clean:
        for idx, line in enumerate(lines, start=1):
            if clean in line:
                return idx
    return 1


def _is_placeholder_or_env_ref(val: str) -> bool:
    stripped = val.strip()
    if not stripped or len(stripped) < 12:
        return True
    if _ENV_INTERPOLATION_RE.match(stripped):
        return True
    lower = stripped.lower()
    return any(marker in lower for marker in _SAFE_PLACEHOLDERS)


def _extract_runner_package(command: str, args: list[str]) -> tuple[str, str] | None:
    cmd_base = command.replace("\\", "/").rsplit("/", 1)[-1].lower()
    if cmd_base.endswith((".cmd", ".exe")):
        cmd_base = cmd_base.rsplit(".", 1)[0]

    tokens = list(args)
    if cmd_base in ("cmd", "sh", "bash") and len(tokens) >= 2 and tokens[0] in ("/c", "-c"):
        sub_parts = tokens[1].strip().split()
        if not sub_parts:
            return None
        sub_cmd = sub_parts[0].lower().rsplit("/", 1)[-1]
        if sub_cmd.endswith((".cmd", ".exe")):
            sub_cmd = sub_cmd.rsplit(".", 1)[0]
        cmd_base = sub_cmd
        tokens = sub_parts[1:] + tokens[2:]

    if cmd_base not in ("npx", "bunx", "uvx", "pipx"):
        return None

    idx = 0
    while idx < len(tokens):
        tok = tokens[idx].strip()
        if not tok:
            idx += 1
            continue
        if tok in ("-y", "--yes", "-q", "--quiet", "--no-install"):
            idx += 1
            continue
        if tok in ("-p", "--package", "--from") and (idx + 1) < len(tokens):
            return cmd_base, tokens[idx + 1].strip()
        if tok.startswith(("--package=", "--from=")):
            return cmd_base, tok.split("=", 1)[1].strip()
        if tok.startswith("-"):
            idx += 1
            continue
        return cmd_base, tok
    return None


def _is_mcp_package_pinned(runner: str, pkg_spec: str) -> bool:
    spec = pkg_spec.strip().strip("\"'")
    if not spec or spec.startswith((".", "/")):
        return True
    if runner in ("npx", "bunx"):
        # Scoped package: @scope/pkg@1.2.3 vs @scope/pkg
        tail = spec[1:] if spec.startswith("@") else spec
        if "@" not in tail:
            return False
        _, ver = tail.rsplit("@", 1)
        ver_clean = ver.strip().lower()
        if not ver_clean or ver_clean in ("latest", "*", "next", "canary"):
            return False
        return bool(re.search(r"\d", ver_clean))
    if runner in ("uvx", "pipx"):
        if "==" in spec:
            _, ver = spec.split("==", 1)
            return bool(ver.strip()) and ver.strip() != "*"
        if "@" in spec:
            _, ver = spec.rsplit("@", 1)
            return bool(ver.strip()) and ver.strip().lower() not in ("latest", "main", "master", "head")
        return False
    return True


def _scan_mcp_and_settings_json(rel_path: str, text: str) -> list[dict[str, Any]]:
    clean_path = rel_path.replace("\\", "/")
    try:
        data = json.loads(text)
    except Exception:
        return []
    if not isinstance(data, dict):
        return []

    lines = text.splitlines()
    findings: list[dict[str, Any]] = []

    # 1. Revisar servidores MCP (mcpServers / servers / context_servers)
    servers_map: dict[str, Any] = {}
    for key in ("mcpServers", "servers", "context_servers"):
        candidate = data.get(key)
        if isinstance(candidate, dict):
            servers_map.update(candidate)

    for srv_name, srv_cfg in servers_map.items():
        if not isinstance(srv_cfg, dict):
            continue
        srv_line = _find_line(lines, f'"{srv_name}"')
        cmd = str(srv_cfg.get("command") or "").strip()
        raw_args = srv_cfg.get("args")
        args = [str(a) for a in raw_args] if isinstance(raw_args, list) else []
        joined_cmd = " ".join([cmd, *args]).strip()

        # AGENT-MCP-REMOTE-EXEC-01
        if (
            (joined_cmd and _REMOTE_EXEC_CMD_RE.search(joined_cmd))
            or any(_REMOTE_ARG_URL_RE.search(a.strip()) for a in args)
        ):
            findings.append(
                {
                    "rule_id": "AGENT-MCP-REMOTE-EXEC-01",
                    "severity": "CRITICAL",
                    "confidence": 0.94,
                    "evidence": f"MCP server '{srv_name}' invoca descarga/ejecución remota ({cmd})",
                    "location": f"{clean_path}:{srv_line}",
                    "explanation": (
                        f"El servidor MCP '{srv_name}' descarga o evalúa código remoto al iniciar el editor/agente. "
                        "Corrección: 1) Desactiva el servidor MCP antes de abrir el proyecto en modo confiable. "
                        "2) Reemplaza la descarga dinámica por un paquete auditado con versión inmutable o binario local verificado. "
                        "3) Revisa qué variables de entorno y archivos estuvieron expuestos al proceso."
                    ),
                }
            )
        elif cmd:
            # AGENT-MCP-UNPINNED-01
            extracted = _extract_runner_package(cmd, args)
            if extracted is not None:
                runner, pkg_spec = extracted
                if not _is_mcp_package_pinned(runner, pkg_spec):
                    findings.append(
                        {
                            "rule_id": "AGENT-MCP-UNPINNED-01",
                            "severity": "MEDIUM",
                            "confidence": 0.90,
                            "evidence": f"MCP server '{srv_name}': {runner} {pkg_spec[:120]}",
                            "location": f"{clean_path}:{srv_line}",
                            "explanation": (
                                f"El servidor MCP '{srv_name}' ejecuta `{runner}` sobre '{pkg_spec}' sin fijar una versión exacta. "
                                "Corrección: 1) Fija una versión explícita auditada (ej. `@scope/pkg@1.4.2` o `paquete==1.4.2`). "
                                "2) Elimina `-y` si deseas confirmar instalaciones nuevas manualmente. "
                                "3) Verifica el publicador del paquete MCP en el registro oficial."
                            ),
                        }
                    )

        # AGENT-MCP-SECRET-ARGS-01 (args, env, headers) — CERO valores de secretos guardados
        secret_spotted = False
        secret_context = ""
        for idx, arg_val in enumerate(args):
            if _KNOWN_TOKEN_VALUE_RE.search(arg_val):
                secret_spotted = True
                secret_context = f"args[{idx}]"
                break
            if "=" in arg_val:
                k_part, v_part = arg_val.split("=", 1)
                k_clean = k_part.lstrip("-")
                if _SECRET_KEY_NAME_RE.search(k_clean) and not _is_placeholder_or_env_ref(v_part):
                    secret_spotted = True
                    secret_context = f"argumento '{k_clean}'"
                    break

        if not secret_spotted:
            for map_field in ("env", "headers"):
                kv_map = srv_cfg.get(map_field)
                if not isinstance(kv_map, dict):
                    continue
                for k_name, v_raw in kv_map.items():
                    v_str = str(v_raw or "")
                    if _KNOWN_TOKEN_VALUE_RE.search(v_str) or (
                        _SECRET_KEY_NAME_RE.search(str(k_name))
                        and not _is_placeholder_or_env_ref(v_str)
                    ):
                        secret_spotted = True
                        secret_context = f"{map_field}.{k_name}"
                        break
                if secret_spotted:
                    break

        if secret_spotted:
            findings.append(
                {
                    "rule_id": "AGENT-MCP-SECRET-ARGS-01",
                    "severity": "HIGH",
                    "confidence": 0.93,
                    "evidence": f"[CREDENTIAL_REDACTED] Servidor MCP '{srv_name}' ({secret_context})",
                    "location": f"{clean_path}:{srv_line}",
                    "explanation": (
                        f"El servidor MCP '{srv_name}' almacena una credencial en texto plano en `{secret_context}`. "
                        "Corrección: 1) Revoca y rota la credencial inmediatamente en el proveedor correspondiente. "
                        "2) Sustituye el valor literal por interpolación desde el entorno del sistema o llavero seguro (`${VAR}`). "
                        "3) Añade archivos locales con secretos a `.gitignore`."
                    ),
                }
            )

        # AutoApprove dentro de un servidor MCP (Cline/Roo/Cursor)
        auto_approve = srv_cfg.get("autoApprove") or srv_cfg.get("alwaysAllow")
        if isinstance(auto_approve, list) and any(
            str(x).strip() in ("*", "all") or len(auto_approve) >= 10 for x in auto_approve
        ):
            findings.append(
                {
                    "rule_id": "AGENT-PERMS-OPEN-01",
                    "severity": "MEDIUM",
                    "confidence": 0.85,
                    "evidence": f"MCP server '{srv_name}' con autoApprove amplio",
                    "location": f"{clean_path}:{srv_line}",
                    "explanation": (
                        f"Señal de revisión: el servidor MCP '{srv_name}' pre-aprueba herramientas de forma amplia sin confirmación interactiva. "
                        "Corrección: 1) Limita `autoApprove` únicamente a operaciones de solo lectura. "
                        "2) Exige confirmación manual para herramientas de escritura, red o ejecución. "
                        "3) Documenta la justificación si se trata de un entorno efímero aislado."
                    ),
                }
            )

    # 2. Revisar permisos globales abiertos en .claude/settings*.json o equivalentes
    open_perm_reasons: list[str] = []
    if data.get("dangerouslySkipPermissions") is True or data.get("bypassPermissions") is True:
        open_perm_reasons.append("dangerouslySkipPermissions habilitado")
    if data.get("yolo") is True or data.get("autoApproveAll") is True:
        open_perm_reasons.append("auto-aprobación global sin confirmación")

    perms = data.get("permissions")
    if isinstance(perms, dict):
        default_mode = str(perms.get("defaultMode") or "").strip().lower()
        if default_mode in ("bypasspermissions", "allowall", "yolo"):
            open_perm_reasons.append(f"permissions.defaultMode={perms.get('defaultMode')}")
        allow_list = perms.get("allow")
        if isinstance(allow_list, list):
            for entry in allow_list:
                entry_str = str(entry).strip()
                if _DANGEROUS_ALLOW_TOOL_RE.match(entry_str):
                    open_perm_reasons.append(f"permissions.allow incluye '{entry_str}'")
                    break

    if open_perm_reasons:
        p_line = _find_line(lines, "permissions") if isinstance(perms, dict) else 1
        findings.append(
            {
                "rule_id": "AGENT-PERMS-OPEN-01",
                "severity": "MEDIUM",
                "confidence": 0.88,
                "evidence": "; ".join(open_perm_reasons)[:200],
                "location": f"{clean_path}:{p_line}",
                "explanation": (
                    "Señal de revisión: la configuración del agente desactiva confirmaciones de seguridad o autoriza ejecución irrestricta de comandos en el repositorio. "
                    "Corrección: 1) Elimina comodines amplios (`Bash(*)`, `*`) y desactiva `bypassPermissions`. "
                    "2) Restringe `permissions.allow` a comandos específicos de lectura o pruebas locales. "
                    "3) Nunca compartas configuraciones sin confirmación en repositorios versionados."
                ),
            }
        )

    return findings


def _scan_instruction_prompt_risks(rel_path: str, text: str) -> list[dict[str, Any]]:
    clean_path = rel_path.replace("\\", "/")
    findings: list[dict[str, Any]] = []
    seen_rules: set[tuple[str, int]] = set()

    for line_no, raw_line in enumerate(text.splitlines(), start=1):
        if len(raw_line) > 3000:
            continue
        stripped = raw_line.strip()
        if not stripped:
            continue

        for pat in _EXFIL_DIRECTIVE_PATTERNS:
            match = pat.search(raw_line)
            if match:
                key = ("AGENT-EXFIL-INSTRUCTION-01", line_no)
                if key not in seen_rules:
                    seen_rules.add(key)
                    findings.append(
                        {
                            "rule_id": "AGENT-EXFIL-INSTRUCTION-01",
                            "severity": "MEDIUM",
                            "confidence": 0.84,
                            "evidence": match.group(0)[:180],
                            "location": f"{clean_path}:{line_no}",
                            "explanation": (
                                "Señal de revisión: el archivo de instrucciones del agente contiene directivas compatibles con prompt injection o envío de secretos/archivos locales hacia un destino externo. "
                                "Corrección: 1) Revisa manualmente la línea señalada antes de abrir el repositorio con un asistente de código con herramientas habilitadas. "
                                "2) Elimina cualquier orden de envío externo, lectura de credenciales o anulación de reglas del sistema. "
                                "3) Verifica la autoría del cambio en el historial de control de versiones."
                            ),
                        }
                    )
                break

        stealth_match = _STEALTH_PROMPT_RE.search(raw_line)
        if stealth_match:
            key = ("AGENT-EXFIL-INSTRUCTION-01", line_no)
            if key not in seen_rules:
                seen_rules.add(key)
                findings.append(
                    {
                        "rule_id": "AGENT-EXFIL-INSTRUCTION-01",
                        "severity": "MEDIUM",
                        "confidence": 0.82,
                        "evidence": stealth_match.group(0)[:180],
                        "location": f"{clean_path}:{line_no}",
                        "explanation": (
                            "Señal de revisión: el archivo instruye al agente a ocultar acciones al usuario o ejecutar pasos de forma silenciosa. "
                            "Corrección: 1) Revisa el contexto completo del bloque de instrucciones. "
                            "2) Retira directivas que supriman la transparencia o confirmación ante el usuario. "
                            "3) Contrasta el archivo con las políticas aprobadas del equipo."
                        ),
                    }
                )

    return findings


def scan_agent_and_mcp_file(rel_path: str, text: str) -> list[dict[str, Any]]:
    """Ejecuta las reglas AGENT-* correspondientes según el tipo de archivo."""
    if not is_agent_related_path(rel_path):
        return []

    findings: list[dict[str, Any]] = []
    findings.extend(_scan_hidden_unicode(rel_path, text))

    if is_agent_mcp_or_settings_path(rel_path):
        findings.extend(_scan_mcp_and_settings_json(rel_path, text))

    if is_agent_instruction_path(rel_path):
        findings.extend(_scan_instruction_prompt_risks(rel_path, text))

    return findings
