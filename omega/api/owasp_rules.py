import re
from urllib.parse import unquote

OWASP_INJECTION_PATTERNS = [
    (re.compile(r"(?:<script|%3cscript|javascript:|onerror\s*=|onload\s*=|alert\s*\()", re.IGNORECASE), "Posible payload XSS (Cross-Site Scripting) en la URL"),
    (re.compile(r"(?:\bunion\b.+\bselect\b|'\s*or\s*1\s*=\s*1|\bdrop\s+table\b|--\s*$)", re.IGNORECASE), "Posible patrón de inyección SQL (SQLi) en parámetros"),
    (re.compile(r"(?:\.\./|\.\.%2f|\$\{jndi:|;\s*(?:wget|curl|bash|sh|cmd)\b)", re.IGNORECASE), "Posible Path Traversal, JNDI (Log4Shell) o Command Injection"),
]

OWASP_REDIRECT_PARAM_RE = re.compile(
    r"(?:^|[?&])(?:redirect|redirect_uri|next|url|target|dest|returnurl|continue)=https?://",
    re.IGNORECASE,
)

OWASP_INTERNAL_TARGET_RE = re.compile(
    r"^(?:127\.|10\.|192\.168\.|172\.(?:1[6-9]|2\d|3[01])\.|169\.254\.|localhost$)",
    re.IGNORECASE,
)

WAREZ_PIRACY_RE = re.compile(
    r"(?:elenemigos|elamigos|pivigames|igg-games|oceanofgames|fitgirl|skidrow|codex|warez|keygen|crack(?:ed)?|repack|kmspico|activator|mod-?apk|torrent|cheat-?engine)",
    re.IGNORECASE,
)

DANGEROUS_EXT_RE = re.compile(
    r"\.(?:exe|msi|bat|cmd|ps1|vbs|js|jar|scr|apk|ipa|iso|dmg|rar|7z)(?:$|[?#])",
    re.IGNORECASE,
)

PHISHING_BRAND_RE = re.compile(
    r"(?:bancolombia|nequi|daviplata|davivienda|dian|paypal|microsoft|apple|icloud|whatsapp|google|binance|metamask|bbva|banco|colpatria|avvillas)",
    re.IGNORECASE,
)

PHISHING_ACTION_RE = re.compile(
    r"(?:login|signin|verify|verificacion|secure|seguridad|update|actualiza|actualizacion|soporte|support|wallet|cuenta|factura|bloqueo|phishing|malware|testsafebrowsing|credential|auth)",
    re.IGNORECASE,
)

OFFICIAL_BRAND_ROOTS = {
    "bancolombia.com",
    "nequi.com.co",
    "daviplata.com",
    "davivienda.com",
    "dian.gov.co",
    "paypal.com",
    "microsoft.com",
    "apple.com",
    "icloud.com",
    "whatsapp.com",
    "google.com",
    "binance.com",
    "metamask.io",
}

SHARED_HOSTING_ROOTS = {
    "appspot.com",
    "github.io",
    "vercel.app",
    "netlify.app",
    "pages.dev",
    "web.app",
    "firebaseapp.com",
    "workers.dev",
    "herokuapp.com",
    "blogspot.com",
    "onrender.com",
    "glitch.me",
}

ARTIFACT_OWASP_RULES = [
    (
        "OWASP-A02-CRYPTO-SECRET",
        "A02:2021 Cryptographic Failures",
        "HIGH",
        "Exposición de clave privada o secreto hardcodeado",
        re.compile(r"(?:-----BEGIN (?:RSA|EC|DSA|OPENSSH|PGP) PRIVATE KEY-----|AKIA[0-9A-Z]{16}|ghp_[A-Za-z0-9]{20,}|AIza[0-9A-Za-z\-_]{30,})"),
    ),
    (
        "OWASP-A03-INJECTION",
        "A03:2021 Injection",
        "HIGH",
        "Patrón de ejecución de código o inyección (XSS/Command/SQLi)",
        re.compile(r"(?:<script\b|eval\s*\(|os\.system\s*\(|Runtime\.getRuntime\(\)\.exec|\bunion\s+select\b)", re.IGNORECASE),
    ),
    (
        "OWASP-A05-MISCONFIG",
        "A05:2021 Security Misconfiguration",
        "MEDIUM",
        "Deshabilitación de verificación TLS o configuración insegura",
        re.compile(r"(?:verify\s*=\s*False|SSL_VERIFY\s*=\s*false|rejectUnauthorized\s*:\s*false|Access-Control-Allow-Origin:\s*\*)", re.IGNORECASE),
    ),
    (
        "OWASP-A08-DROPPER",
        "A08:2021 Software and Data Integrity Failures",
        "HIGH",
        "Descarga y ejecución remota sin verificación de integridad",
        re.compile(r"(?:(?:curl|wget)[^\n|]{1,120}\|\s*(?:sh|bash|zsh)|powershell(?:\.exe)?\s+.*-(?:enc|encodedcommand)\b|Invoke-Expression\b)", re.IGNORECASE),
    ),
]


def evaluate_url_owasp(normalized_url: str, host: str, parsed, cert_records: int | None) -> list[dict]:
    """Evalúa reglas pasivas alineadas a OWASP Top 10 sobre la URL, esquema y certificados CT."""
    findings: list[dict] = []
    decoded_url = unquote(normalized_url)
    path_and_query = f"{parsed.path or ''}?{parsed.query or ''}"

    # OWASP A02: Cryptographic Failures (sin TLS / sin certificados CT)
    if parsed.scheme == "http":
        findings.append({
            "rule_id": "OWASP-A02-NO-TLS",
            "category": "A02:2021 Cryptographic Failures",
            "severity": "MEDIUM",
            "title": "Enlace sin cifrado TLS/HTTPS",
            "detail": "La URL utiliza HTTP en texto plano; el tráfico y credenciales pueden ser interceptados o alterados.",
        })

    if cert_records == 0:
        findings.append({
            "rule_id": "OWASP-A02-NO-CT-CERT",
            "category": "A02:2021 Cryptographic Failures",
            "severity": "MEDIUM",
            "title": "Dominio sin certificados TLS en Certificate Transparency",
            "detail": "No se encontraron certificados TLS emitidos para este dominio en crt.sh (posible sitio sin certificado válido o infraestructura recién desplegada).",
        })

    # OWASP A01: Broken Access Control / Open Redirect / Userinfo masking / SSRF
    if parsed.username or parsed.password or "@" in (parsed.netloc or ""):
        findings.append({
            "rule_id": "OWASP-A01-USERINFO-MASK",
            "category": "A01:2021 Broken Access Control",
            "severity": "HIGH",
            "title": "Ofuscación de destino con '@' en la autoridad URL",
            "detail": "El uso de usuario@host oculta el dominio real al que se conectará el navegador.",
        })

    if OWASP_REDIRECT_PARAM_RE.search(decoded_url):
        findings.append({
            "rule_id": "OWASP-A01-OPEN-REDIRECT",
            "category": "A01:2021 Broken Access Control",
            "severity": "HIGH",
            "title": "Parámetro de redirección externa (Open Redirect)",
            "detail": "Contiene un parámetro de redirección hacia otra URL externa, técnica frecuente en phishing.",
        })

    if OWASP_INTERNAL_TARGET_RE.match(host):
        findings.append({
            "rule_id": "OWASP-A10-SSRF-TARGET",
            "category": "A10:2021 Server-Side Request Forgery",
            "severity": "HIGH",
            "title": "Apunta a dirección interna, loopback o metadata cloud",
            "detail": "El host corresponde a una red privada o de metadatos (riesgo de SSRF).",
        })

    # OWASP A03: Injection
    for pattern, detail in OWASP_INJECTION_PATTERNS:
        if pattern.search(decoded_url):
            findings.append({
                "rule_id": "OWASP-A03-INJECTION",
                "category": "A03:2021 Injection",
                "severity": "HIGH",
                "title": "Patrón de inyección detectado en la URL",
                "detail": detail,
            })
            break

    # OWASP A08: Software & Data Integrity Failures (warez, piratería, typosquatting, ejecutables)
    warez_match = WAREZ_PIRACY_RE.search(host) or WAREZ_PIRACY_RE.search(path_and_query)
    ext_match = DANGEROUS_EXT_RE.search(parsed.path or "")
    if warez_match or ext_match:
        severity = "HIGH" if (warez_match and (ext_match or parsed.scheme == "http" or cert_records == 0)) else "MEDIUM"
        reasons = []
        if warez_match:
            reasons.append(f"patrón de descarga no oficial/warez o typosquatting ('{warez_match.group(0)}')")
        if ext_match:
            reasons.append(f"enlace directo a binario/archivo potencialmente riesgoso ('{ext_match.group(0)}')")
        findings.append({
            "rule_id": "OWASP-A08-INTEGRITY-RISK",
            "category": "A08:2021 Software and Data Integrity Failures",
            "severity": severity,
            "title": "Vector de riesgo de integridad / distribución de software no verificado",
            "detail": "Detectado " + " y ".join(reasons) + ". Los sitios de repacks/piratería o descargas directas sin verificación suelen distribuir infostealers o troyanos.",
        })

    # OWASP A07: Identification and Authentication Failures (Phishing / Suplantación en URL completa)
    parts = host.lower().strip(".").split(".")
    root_domain = ".".join(parts[-2:]) if len(parts) >= 2 else host.lower()
    is_official_brand = root_domain in OFFICIAL_BRAND_ROOTS
    is_shared_paas = root_domain in SHARED_HOSTING_ROOTS and host.lower() != root_domain

    brand_in_url = PHISHING_BRAND_RE.search(host) or PHISHING_BRAND_RE.search(path_and_query)
    action_in_url = PHISHING_ACTION_RE.search(host) or PHISHING_ACTION_RE.search(path_and_query)

    if is_shared_paas and (brand_in_url or action_in_url):
        findings.append({
            "rule_id": "OWASP-A07-PAAS-PHISHING",
            "category": "A07:2021 Identification and Authentication Failures",
            "severity": "HIGH",
            "title": "Subdominio o ruta sospechosa en servicio de alojamiento compartido",
            "detail": f"La URL completa se aloja en infraestructura compartida ({root_domain}) pero incluye indicadores de suplantación o amenaza en el subdominio o ruta ({host}{parsed.path or ''}).",
        })
    elif not is_official_brand and (
        (brand_in_url and action_in_url)
        or (brand_in_url and host.lower() != root_domain)
        or (action_in_url and (host.count("-") >= 1 or "/phishing" in path_and_query.lower() or "/malware" in path_and_query.lower()))
    ):
        severity = "HIGH" if (brand_in_url and action_in_url) or "phishing" in decoded_url.lower() or "testsafebrowsing" in host.lower() else "MEDIUM"
        findings.append({
            "rule_id": "OWASP-A07-PHISHING-LURE",
            "category": "A07:2021 Identification and Authentication Failures",
            "severity": severity,
            "title": "Señuelo de suplantación o captura de credenciales en URL completa",
            "detail": "El dominio, subdominio o ruta contiene términos sensibles (marca/entidad o acción de verificación/login) fuera del dominio oficial, independientemente de si usa HTTPS.",
        })

    return findings


def scan_artifacts_with_owasp(artifacts: list[dict]) -> list[dict]:
    """Evalúa artefactos y payloads con reglas estáticas OWASP Top 10 (complemento a YARA)."""
    hits: list[dict] = []
    seen: set[tuple[str, str]] = set()
    for art in artifacts or []:
        source = str(art.get("filename") or art.get("path") or art.get("source") or art.get("name") or "artifact")
        raw = art.get("bytes") or art.get("content") or art.get("data") or art.get("text") or ""
        if isinstance(raw, bytes):
            text = raw.decode("utf-8", errors="ignore")
        else:
            text = str(raw)
        if not text:
            continue
        for rule_id, category, severity, title, regex in ARTIFACT_OWASP_RULES:
            if regex.search(text):
                key = (rule_id, source)
                if key in seen:
                    continue
                seen.add(key)
                hits.append({
                    "rule_id": rule_id,
                    "category": category,
                    "severity": severity,
                    "title": title,
                    "source": source,
                })
    return hits


_CODE_EXTENSIONS = (
    ".py",
    ".js",
    ".jsx",
    ".ts",
    ".tsx",
    ".mjs",
    ".cjs",
    ".java",
    ".kt",
    ".go",
    ".rb",
    ".php",
    ".cs",
    ".rs",
)

_SKIPPED_DIR_MARKERS = (
    "/dist/",
    "/build/",
    "/node_modules/",
    "/target/",
    "/vendor/",
    "/coverage/",
    "/.git/",
    "/test/",
    "/tests/",
    "/__tests__/",
    "/fixtures/",
    "/mocks/",
)

_SAFE_YAML_LOADERS_RE = re.compile(r"\b(?:SafeLoader|CSafeLoader|BaseLoader)\b")

REPO_STATIC_OWASP_RULES: tuple[dict[str, object], ...] = (
    {
        "rule_id": "OWASP-A01-PATH-TRAVERSAL-01",
        "category": "A01:2021 Broken Access Control",
        "cwe": "CWE-22",
        "severity": "HIGH",
        "confidence": 0.86,
        "title": "Acceso a rutas de archivos con entrada externa sin normalizar (Path Traversal)",
        "pattern": re.compile(
            r"(?:\bopen|\bos\.(?:remove|unlink)|\bshutil\.rmtree|\bfs\.(?:readFile|readFileSync|createReadStream|unlink|writeFile|writeFileSync)|\bPaths\.get|\bnew\s+File(?:InputStream|OutputStream|Reader)?)\s*\([^)\n]{0,140}\b(?:req\.(?:query|params|body)|request\.(?:args|form|GET|POST|query_params)|getParameter\s*\()",
        ),
        "explanation": (
            "OWASP A01:2021 (CWE-22): Se pasa entrada controlada por el usuario directamente a una operación de sistema de archivos. "
            "Corrección: 1) Resuelve la ruta canónica (Path.resolve / realpath). "
            "2) Verifica que permanezca dentro del directorio base permitido antes de abrir el archivo. "
            "3) Rechaza nombres con separadores de ruta o secuencias '..'."
        ),
    },
    {
        "rule_id": "OWASP-A02-WEAK-CRYPTO-01",
        "category": "A02:2021 Cryptographic Failures",
        "cwe": "CWE-327",
        "severity": "MEDIUM",
        "confidence": 0.88,
        "title": "Uso de cifrado débil o hash inseguro para credenciales",
        "pattern": re.compile(
            r"(?:Cipher\.getInstance\s*\(\s*[\"'](?:DES|DESede|RC4|ARCFOUR|AES/ECB)\b|CryptoJS\.(?:DES|RC4|TripleDES)\.|createCipheriv\s*\(\s*[\"'](?:des|rc4|aes-\d+-ecb)\b|hashlib\.(?:md5|sha1)\s*\([^)\n]{0,90}password|MessageDigest\.getInstance\s*\(\s*[\"'](?:MD5|SHA-1)[\"']\s*\)[^\n]{0,80}password)",
            re.IGNORECASE,
        ),
        "explanation": (
            "OWASP A02:2021 (CWE-327): Se detectó un algoritmo criptográfico obsoleto (DES/RC4/AES-ECB) o hash rápido (MD5/SHA-1) sobre contraseñas. "
            "Corrección: 1) Usa AES-256-GCM o ChaCha20-Poly1305 para cifrado autenticado. "
            "2) Emplea Argon2id, bcrypt o scrypt para derivación/almacenamiento de contraseñas. "
            "3) Re-emite o migra los valores protegidos con el algoritmo anterior."
        ),
    },
    {
        "rule_id": "OWASP-A03-SQL-INJECTION-01",
        "category": "A03:2021 Injection",
        "cwe": "CWE-89",
        "severity": "CRITICAL",
        "confidence": 0.91,
        "title": "Construcción dinámica de consulta SQL mediante concatenación o interpolación",
        "pattern": re.compile(
            r"(?:\b(?:execute|executemany|query|rawQuery|createNativeQuery|createQuery|queryForObject)\s*\(\s*(?:"
            r"f\"[^\"\n]{0,160}\b(?:SELECT|INSERT|UPDATE|DELETE)\b[^\"\n]*\{|"
            r"f'[^'\n]{0,160}\b(?:SELECT|INSERT|UPDATE|DELETE)\b[^'\n]*\{|"
            r"`[^`\n]{0,160}\b(?:SELECT|INSERT|UPDATE|DELETE)\b[^`\n]*\$\{|"
            r"\"[^\"\n]{0,160}\b(?:SELECT|INSERT|UPDATE|DELETE)\b[^\"\n]*\"\s*(?:\+|%)|"
            r"'[^'\n]{0,160}\b(?:SELECT|INSERT|UPDATE|DELETE)\b[^'\n]*'\s*(?:\+|%)"
            r"))",
            re.IGNORECASE,
        ),
        "explanation": (
            "OWASP A03:2021 (CWE-89): La sentencia SQL interpola o concatena variables directamente en la cadena de consulta. "
            "Corrección: 1) Sustituye la concatenación por consultas parametrizadas o PreparedStatement (?, :param, $1). "
            "2) Valida identificadores dinámicos (columnas/tablas) contra una lista blanca estricta. "
            "3) Ejecuta pruebas con entradas especiales para confirmar que los parámetros viajan separados del SQL."
        ),
    },
    {
        "rule_id": "OWASP-A03-CMD-INJECTION-01",
        "category": "A03:2021 Injection",
        "cwe": "CWE-78",
        "severity": "CRITICAL",
        "confidence": 0.90,
        "title": "Ejecución de comandos del sistema con shell habilitado o interpolación",
        "pattern": re.compile(
            r"(?:subprocess\.(?:run|Popen|call|check_output)\s*\([^)\n]{0,160}shell\s*=\s*True|\bos\.system\s*\(\s*(?:f[\"']|[\"'][^\"'\n]*[\"']\s*\+|[A-Za-z_][\w.]*\s*\))|\b(?:child_process\.)?exec(?:Sync)?\s*\(\s*(?:`[^`\n]*\$\{|[\"'][^\"'\n]*[\"']\s*\+)|Runtime\.getRuntime\(\)\.exec\s*\([^)\n]{0,120}\+)",
        ),
        "explanation": (
            "OWASP A03:2021 (CWE-78): Se invoca un intérprete de comandos del sistema con argumentos construidos dinámicamente. "
            "Corrección: 1) Reemplaza la llamada por APIs sin shell (subprocess.run([bin, arg], shell=False) o execFile). "
            "2) Valida los argumentos frente a un patrón estricto permitido y rechaza metacaracteres de shell. "
            "3) Ejecuta el proceso con privilegios mínimos y timeout explícito."
        ),
    },
    {
        "rule_id": "OWASP-A03-UNSAFE-EVAL-01",
        "category": "A03:2021 Injection",
        "cwe": "CWE-95",
        "severity": "HIGH",
        "confidence": 0.89,
        "title": "Evaluación dinámica de código con datos de entrada externos",
        "pattern": re.compile(
            r"\b(?:eval|exec|new\s+Function)\s*\([^)\n]{0,140}\b(?:req\.|request\.|params\b|query\b|body\b|user_input\b|untrusted)",
        ),
        "explanation": (
            "OWASP A03:2021 (CWE-95): Se evalúa dinámicamente una cadena vinculada a entrada externa mediante eval/exec/Function. "
            "Corrección: 1) Elimina eval/exec y usa json.loads, ast.literal_eval o un parser declarativo seguro. "
            "2) Mapea operaciones permitidas mediante una tabla cerrada de funciones. "
            "3) Añade controles de regresión para impedir reintroducir evaluación dinámica."
        ),
    },
    {
        "rule_id": "OWASP-A05-TLS-VERIFY-DISABLED-01",
        "category": "A05:2021 Security Misconfiguration",
        "cwe": "CWE-295",
        "severity": "HIGH",
        "confidence": 0.92,
        "title": "Validación de certificados TLS/SSL deshabilitada explícitamente",
        "pattern": re.compile(
            r"(?:\bverify\s*=\s*False\b|\brejectUnauthorized\s*:\s*false\b|NODE_TLS_REJECT_UNAUTHORIZED\s*=\s*[\"']?0[\"']?|\bInsecureSkipVerify\s*:\s*true\b|\bTrustAllStrategy\.INSTANCE\b|\bNoopHostnameVerifier\.INSTANCE\b)",
        ),
        "explanation": (
            "OWASP A05:2021 (CWE-295): El cliente HTTP desactiva la validación del certificado TLS, permitiendo interceptación Man-in-the-Middle. "
            "Corrección: 1) Restaura verify=True / rejectUnauthorized: true en todos los entornos productivos. "
            "2) Si usas una CA interna, configura el bundle de certificados de confianza (SSL_CERT_FILE / ca). "
            "3) Impide que banderas de depuración local lleguen a configuración desplegable."
        ),
    },
    {
        "rule_id": "OWASP-A05-CORS-WILDCARD-01",
        "category": "A05:2021 Security Misconfiguration",
        "cwe": "CWE-942",
        "severity": "MEDIUM",
        "confidence": 0.80,
        "title": "Política CORS permisiva con comodín de origen ('*')",
        "pattern": re.compile(
            r"(?:Access-Control-Allow-Origin[\"']?\s*[:,]\s*[\"']\*[\"']|\ballow_origins\s*=\s*\[\s*[\"']\*[\"']\s*\]|\ballowedOrigins\s*\(\s*[\"']\*[\"']\s*\)|\ballowedOriginPatterns\s*\(\s*[\"']\*[\"']\s*\))",
        ),
        "explanation": (
            "OWASP A05:2021 (CWE-942): La política CORS expone respuestas a cualquier origen mediante '*'. "
            "Corrección: 1) Declara una lista explícita de dominios confiables por entorno. "
            "2) Nunca combines orígenes abiertos o reflejados con credenciales/cookies (allowCredentials). "
            "3) Limita los métodos y cabeceras permitidas al mínimo requerido por la API."
        ),
    },
    {
        "rule_id": "OWASP-A07-JWT-NONE-ALG-01",
        "category": "A07:2021 Identification and Authentication Failures",
        "cwe": "CWE-347",
        "severity": "CRITICAL",
        "confidence": 0.94,
        "title": "Verificación de firma JWT desactivada o algoritmo 'none' habilitado",
        "pattern": re.compile(
            r"(?:verify_signature[\"']?\s*:\s*(?:False|false)|\balgorithms\s*[:=]\s*\[[^\]]{0,80}[\"']none[\"']|\bjwt\.decode\s*\([^)\n]{0,140}\bverify\s*=\s*False\b)",
            re.IGNORECASE,
        ),
        "explanation": (
            "OWASP A07:2021 (CWE-347): El decodificador JWT omite la validación criptográfica de la firma o acepta el algoritmo 'none'. "
            "Corrección: 1) Exige validación estricta de firma (verify_signature=True) y especifica algoritmos fuertes fijos (ej. RS256/ES256/HS256). "
            "2) Valida los claims obligatorios iss, aud y exp en cada solicitud. "
            "3) Rechaza tokens cuyo encabezado alg no coincida con la llave configurada en servidor."
        ),
    },
    {
        "rule_id": "OWASP-A08-INSECURE-DESERIALIZATION-01",
        "category": "A08:2021 Software and Data Integrity Failures",
        "cwe": "CWE-502",
        "severity": "HIGH",
        "confidence": 0.89,
        "title": "Deserialización insegura de objetos o YAML sin cargador restringido",
        "pattern": re.compile(
            r"(?:\b(?:pickle|cPickle|marshal|dill)\.loads?\s*\(|\byaml\.(?:unsafe_load|full_load|load)\s*\(|\bnew\s+ObjectInputStream\s*\(|\bunserialize\s*\(\s*\$_(?:GET|POST|REQUEST|COOKIE))",
        ),
        "explanation": (
            "OWASP A08:2021 (CWE-502): Se deserializan estructuras binarias o YAML capaces de instanciar objetos arbitrarios y ejecutar código. "
            "Corrección: 1) Sustituye pickle/ObjectInputStream/yaml.load por formatos de datos puros (JSON) o yaml.safe_load. "
            "2) Valida el esquema estricto de entrada antes de procesar el objeto. "
            "3) Si el formato binario es inevitable, exige firma HMAC verificada previa y filtro estricto de clases permitidas."
        ),
    },
    {
        "rule_id": "OWASP-A10-SSRF-SINK-01",
        "category": "A10:2021 Server-Side Request Forgery",
        "cwe": "CWE-918",
        "severity": "HIGH",
        "confidence": 0.85,
        "title": "Solicitud HTTP saliente construida directamente con parámetros del cliente (SSRF)",
        "pattern": re.compile(
            r"(?:\b(?:requests|httpx|axios)\.(?:get|post|put|delete|request|head)\s*\(|\bfetch\s*\(|\burllib\.request\.urlopen\s*\()\s*(?:req\.(?:query|params|body)|request\.(?:args|form|GET|POST|query_params|json))",
        ),
        "explanation": (
            "OWASP A10:2021 (CWE-918): El servidor realiza una petición HTTP hacia una URL recibida directamente desde la solicitud del usuario. "
            "Corrección: 1) Valida el esquema (solo https) y compara el host contra una lista blanca de dominios permitidos. "
            "2) Resuelve el DNS y bloquea rangos privados, loopback, link-local y metadata cloud (169.254.169.254) en cada salto de redirección. "
            "3) Desactiva redirecciones automáticas o revalida el destino en cada salto."
        ),
    },
)

OWASP_RULE_METADATA: dict[str, dict[str, str]] = {
    str(item["rule_id"]): {
        "title": str(item["title"]),
        "category": str(item["category"]),
        "cwe": str(item["cwe"]),
        "severity": str(item["severity"]),
    }
    for item in REPO_STATIC_OWASP_RULES
}


def _is_scannable_source_file(rel_path: str) -> bool:
    norm = "/" + rel_path.replace("\\", "/").lstrip("/")
    lower = norm.lower()
    if lower.endswith((".min.js", ".bundle.js", ".d.ts")):
        return False
    if not lower.endswith(_CODE_EXTENSIONS):
        return False
    if any(marker in lower for marker in _SKIPPED_DIR_MARKERS):
        return False
    base = lower.rsplit("/", 1)[-1]
    if (
        base.startswith("test_")
        or base.endswith(("_test.py", "_test.go", "test.java", "tests.java"))
        or ".test." in base
        or ".spec." in base
    ):
        return False
    return True


def _is_comment_line(stripped: str) -> bool:
    return (
        not stripped
        or stripped.startswith("#")
        or stripped.startswith("//")
        or stripped.startswith("/*")
        or stripped.startswith("*")
        or stripped.startswith("<!--")
    )


def scan_repo_source_with_owasp(rel_path: str, text: str) -> list[dict[str, object]]:
    """Analiza estáticamente código fuente del repositorio con reglas OWASP Top 10:2021 sin ejecutar nada."""
    if not _is_scannable_source_file(rel_path):
        return []

    clean_path = rel_path.replace("\\", "/")
    results: list[dict[str, object]] = []
    seen_rules_in_file: set[tuple[str, int]] = set()

    for line_no, raw_line in enumerate(text.splitlines(), start=1):
        if len(raw_line) > 2000:
            continue
        stripped = raw_line.strip()
        if _is_comment_line(stripped):
            continue

        for rule in REPO_STATIC_OWASP_RULES:
            rule_id = str(rule["rule_id"])
            pattern = rule["pattern"]
            assert isinstance(pattern, re.Pattern)
            match = pattern.search(raw_line)
            if not match:
                continue

            if (
                rule_id == "OWASP-A08-INSECURE-DESERIALIZATION-01"
                and "yaml.load" in match.group(0)
                and _SAFE_YAML_LOADERS_RE.search(raw_line)
            ):
                continue

            key = (rule_id, line_no)
            if key in seen_rules_in_file:
                continue
            seen_rules_in_file.add(key)

            snippet = stripped[:200]
            results.append(
                {
                    "rule_id": rule_id,
                    "severity": str(rule["severity"]),
                    "confidence": float(rule["confidence"]),
                    "title": str(rule["title"]),
                    "category": str(rule["category"]),
                    "cwe": str(rule["cwe"]),
                    "evidence": snippet,
                    "location": f"{clean_path}:{line_no}",
                    "explanation": str(rule["explanation"]),
                }
            )

    return results
