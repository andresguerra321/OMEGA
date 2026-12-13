OMEGA — Plan de implementación: perfiles Developer y Legal
Preparado para Pipe · 13 de diciembre de 2026 · Repositorio: github.com/andresguerra321/OMEGA (rama develop)
1. Resumen ejecutivo
• Meta: cerrar 2026 con una versión publicable, v2.3.0, que haga visible la seguridad de OMEGA y se pueda demostrar a clientes.
• Developer es la cuña comercial: es de autoservicio y el CLI y la GitHub Action ya existen. Por eso recibe casi todo el trabajo de v2.3.0.
• Legal tiene la seguridad más profunda del producto, pero invisible para el usuario. En v2.3.0 se hace visible con el panel de seguridad por expediente. El resto de Legal va a v2.4.0 y v2.5.0.
• Hay una sola persona y quedan 18 días. Las estimaciones son aproximadas y la sección 9 dice qué recortar primero si hay atrasos.
• Lenguaje obligatorio en todo el producto: «sin señales detectadas con las reglas actuales». Nunca «seguro» ni «garantizado», y nunca se promete valor probatorio.
2. Estado verificado del repositorio (13 de diciembre)
• main está en v2.2.0 (25 nov): facturación comercial con Mercado Pago, reportes, Home editorial y correos rediseñados.
• develop está 46 commits por delante de main y 0 por detrás. Ya contiene feat/legal-ficha-caso, feat/organizaciones-espacios y codex/mail-template-ci. feature/legal-quality ya está en main. No hay trabajo suelto en ramas.
• Último commit propio: 27 de noviembre. Desde entonces solo hay ramas de Dependabot.
• En develop y sin publicar: organizaciones y espacios (migraciones V30 a V37), MFA obligatorio, inicio de sesión con Google y OAuth de GitHub, ficha del caso y chequeo de conflictos de Legal, Python portátil para iPhone y daemon de sensor en Rust, y trabajo de landing (carpeta omega-landing/ más los commits de landing).
• Legal: la Fase F0 está cerrada y auditada con veredicto PASS (C1 a C8). Al cierre de F0: mvn 307 pruebas, npm 123, oxlint 0 errores y vite build limpio.
• Developer: el CLI (omega scan, con SARIF/JSON y modo offline) y la GitHub Action compuesta existen en main desde el 20 de noviembre. La fase 4 del plan anterior ya estaba hecha.
• Dependabot: 6 ramas abiertas (CodeQL init, analyze y upload-sarif de 4.39.3 a 4.39.5; setup-python de 5.6.0 a 7.1.0; setup-java de 5.7.0 a 6.3.0; nginx-unprivileged; y Node 22 a 25 en el Dockerfile del frontend).
3. Decisiones por confirmar antes de arrancar
1.  Salida a main de Legal. El documento legal_plan_estado_y_pendientes.md (decisión 4) dice que Legal se fusiona a main solo tras la ruta mínima P0 (F0 + F1 + F3 + W13). Para publicar v2.3.0 con Developer hay que enmendarla: F0 está cerrada y auditada, y lo no terminado queda detrás del guard del perfil LEGAL y de una bandera de módulo (seguridad_despacho). La alternativa es publicar Developer desde una rama sin Legal, que es más costosa.
2.  Permisos de la GitHub App. Hoy es de solo lectura. El Check Run (D3) necesita permiso de checks en escritura, y los PRs de corrección automática (D6) necesitan escritura de contenido y de pull requests. Cambiar permisos obliga a cada instalación a reautorizar y cambia la promesa de «solo lectura». Decide si es opt-in.
3.  Numeración de migraciones. La siguiente libre es V38. Si dos ramas crean migración se coordina el número (como pasó con V34 a V36) y cada una lleva reversa y prueba al estilo de FlywayMigrationFromV29Test.
4.  Aprobar la propuesta Q12 (seguridad del despacho), hoy en pausa.
5.  Nombres comerciales. «Escudo del Código» y «Escudo del Despacho» son nombres de trabajo.
6.  Cuál landing queda: omega-landing/ dentro del monorepo o el repo OMEGA-landing.
7.  Nombre y scope del paquete npm del CLI.
4. Versiones y calendario
• v2.3.0 (cierre de 2026): Developer D1 a D4 y Legal L1.
• v2.4.0 (enero a febrero): Developer D5 y D6; Legal L2 y L3.
• v2.5.0 (febrero a marzo): Legal L4 y L5; después L6 y D7 según prioridad.
Calendario de v2.3.0:
• Dom 13 y lun 14 dic: Fase 0 compartida.
• Lun 14 a jue 17: D1, auditoría de CI/CD y contenedores.
• Vie 18 a lun 21: D2, guardia de agentes de IA.
• Mar 22 a vie 25: D3, revisión de dependencias en PR y omega check.
• Sáb 26 a lun 28: L1, panel de seguridad del expediente.
• Mar 29 y mié 30: D4, release v2.3.0 (merge, tag, QA, documentación).
• Jue 31: margen, video, publicación en LinkedIn y outreach.
Enero a marzo (aproximado y secuencial, porque es una sola persona): D5 del 31 dic al 7 ene; L2 del 8 al 14 ene; D6 del 15 ene al 4 feb; L3 del 5 al 9 feb; L4 del 10 al 21 feb; L5 del 22 feb al 14 mar.
5. Fase 0 compartida (13 y 14 de diciembre)
• Recuperar trabajo local: git status, git stash list y git branch -vv. Ahí puede estar el refactor que quedó sin subir.
• git fetch --all --prune, luego git checkout develop y git pull.
• Crear feat/dev-escudo y feat/legal-escudo desde develop.
• Línea base en verde antes de agregar nada: mvn -B clean test (307 al cierre de F0), npm test (123), vite build, npx oxlint src (0 errores) y pytest del worker en omega/api/tests. Si algo falla, se arregla primero.
• Dependabot: aceptar los tres parches de CodeQL. Revisar por separado setup-python, setup-java, nginx-unprivileged y Node 25 (verificar si es versión LTS y correr la suite en CI). No mezclar esto con trabajo de funcionalidades.
• Documentación: marcar Q12 como aprobada y guardar este documento como docs/dev_escudo_plan.md y docs/legal_escudo_plan.md.
• Prueba de punta a punta del camino de demo de Developer: CLI → SARIF → Code Scanning, y comentario en un PR real.
• Crear el repo omega-demo con casos inofensivos para videos, outreach y pruebas.
PARTE A — DEVELOPER («Escudo del Código»)
A.1 Diagnóstico
• Base sólida: escaneo estático en RAM/tmpfs sin ejecutar código, inventario SBOM (CycloneDX 1.5 y SPDX 2.3), política por tenant y por proyecto (MARK_ONLY, FAIL_PIPELINE, COMMENT_PR), triaje con estados (OPEN, IN_REVIEW, ACCEPTED, FALSE_POSITIVE, FIXED), monitoreo continuo, auditoría de la estación de trabajo, reportes PDF/JSON, CLI con tokens REPO_SCAN y GitHub App con comentario único por PR.
• Reglas actuales (unas 14, centradas en paquetes maliciosos y secretos): NPM-POSTINSTALL-EXEC-01, PYPI-SETUP-EXEC-01, PKG-NEW-OR-RECENT-01, PKG-MAINTAINER-CHANGE-01, PKG-MALICIOUS-ADVISORY-01, PKG-TEMPORAL-CHAIN-01, PKG-TYPOSQUAT-01, CODE-OBFUSCATION-01, SECRET-EXFIL-01 y SECRET-CREDENTIAL-* (IA, AWS, GitHub, OMEGA, llaves privadas, Slack).
• Huecos: en el código del scanner no encontré revisión de workflows de GitHub Actions, de Dockerfile ni de archivos de agentes de IA. Tampoco vi autofix ni hook de pre-commit. La Action vive dentro del monorepo y no hay paquete npm del CLI.
• El benchmark 1.00 de precisión y exhaustividad es sobre un corpus propio y sintético. Sirve para pruebas internas, pero no debe usarse como cifra de venta hasta medirlo contra incidentes reales.
A.2 Objetivo
Pasar de «detecta paquetes maliciosos» a «protege la cadena completa del repositorio» (dependencias, CI/CD, contenedores y agentes de IA), y distribuirlo de forma que un desarrollador lo pruebe en cinco minutos sin hablar contigo.
D1 · Auditoría de CI/CD y contenedores (14 al 17 de diciembre)
Archivos analizados: .github/workflows/*.yml y .yaml, Dockerfile, Dockerfile. y *.dockerfile.
Reglas nuevas (IDs y pesos iniciales propuestos; se calibran con el benchmark):
• GHA-UNPINNED-ACTION-01 (15): acciones de terceros que no están fijadas por SHA completo de 40 caracteres.
• GHA-PRT-CHECKOUT-01 (35): pull_request_target combinado con checkout del código del PR y ejecución de ese código.
• GHA-EXPR-INJECTION-01 (30): expresiones no confiables (título, rama o cuerpo del PR) interpoladas dentro de run.
• GHA-PERMS-BROAD-01 (20): permissions write-all o ausencia de permissions con token de escritura.
• DOCKER-CURL-PIPE-SH-01 (30): descarga y ejecución directa de un script remoto.
• DOCKER-ROOT-USER-01 (10), DOCKER-LATEST-TAG-01 (10) y DOCKER-ADD-REMOTE-01 (15).
Trabajo:
• Parser YAML seguro en RAM, sin ejecutar nada, con límites de tamaño y profundidad y protección contra bombas de alias.
• Integrarlo al flujo de repo_scanner con el mismo TTL (SCAN_TTL_SECONDS = 600) y el mismo principio Zero-Retention.
• Mapear a SARIF 2.1.0 (sarif_exporter.py) con ruleId y texto de ayuda.
• Remediación en español por regla, en el formato que ya usa la bandeja de hallazgos (pasos 1 a 3 de «Corrección y verificación»).
• Actualizar docs/repo_scanner.md, docs/repo_scanner_api_contract.md y docs/threat_model_repo_scanner.md.
Pruebas: fixtures positivos y negativos por regla; repo limpio sin falsos positivos; ampliar test_repo_scanner_benchmark.py; YAML hostil (alias recursivos, archivo gigante); cero valores de secretos en base de datos, JSON, SARIF y PDF.
Criterios de aceptación: cada regla con al menos un caso positivo y uno negativo; 0 falsos positivos en el corpus limpio; SARIF válido que respeta el límite de 5.000 resultados por run; las reglas se ven en Hallazgos y Triaje y en los reportes; documentación actualizada.
D2 · Guardia de agentes de IA (18 al 21 de diciembre)
Archivos analizados: archivos de reglas e instrucciones para agentes (por ejemplo .cursorrules, .cursor/rules, AGENTS.md, CLAUDE.md y .github/copilot-instructions.md), configuraciones MCP (por ejemplo .mcp.json y .vscode/mcp.json) y configuraciones de permisos de agentes. La lista exacta se verifica contra la documentación de cada herramienta antes de implementar, porque cambia rápido.
Reglas nuevas (propuestas):
• AGENT-HIDDEN-UNICODE-01 (35): caracteres invisibles, de control, de etiqueta (rango U+E0000) o de anulación bidireccional dentro de archivos de instrucciones, con lista blanca de emoji legítimos.
• AGENT-MCP-REMOTE-EXEC-01 (35): servidores MCP cuyo comando descarga y ejecuta código remoto.
• AGENT-MCP-UNPINNED-01 (15): npx -y o uvx sin versión fija.
• AGENT-MCP-SECRET-ARGS-01 (30): credenciales en claro en argumentos o variables (reutiliza los detectores SECRET-CREDENTIAL-* sin almacenar el valor).
• AGENT-PERMS-OPEN-01 (20): permisos de agente totalmente abiertos o confirmaciones desactivadas.
• AGENT-EXFIL-INSTRUCTION-01 (30): instrucciones que piden enviar datos o credenciales a URLs externas o ejecutar comandos de red.
Control de falsos positivos: las reglas heurísticas (EXFIL y PERMS) salen con severidad «revisar», sin bloquear, hasta medirlas.
Pruebas y aceptación: igual que D1, más fixtures de archivos de instrucciones legítimos y maliciosos y verificación de que ningún valor sensible aparece en la salida. Este módulo es el diferenciador comercial y el mejor material para LinkedIn.
D3 · Revisión de dependencias en PR y omega check (22 al 25 de diciembre)
Trabajo:
• Detectar manifiestos y lockfiles cambiados en el PR (package-lock.json, yarn.lock, pnpm-lock.yaml, requirements*.txt, poetry.lock, Cargo.lock, go.sum y pom.xml, según los ecosistemas del SBOM: npm, pypi, maven, cargo y go).
• Calcular el delta (dependencias nuevas, con versión cambiada y eliminadas), evaluar solo lo nuevo o cambiado con las reglas PKG-* y publicar un único comentario saneado (marcador omega-scan-pr) con la tabla de cambio de riesgo.
• Check Run con estado según la política del tenant (failOnSeverity y acción). Requiere el permiso de checks en escritura (decisión 2 de la sección 3).
• Comando omega check ecosistema:paquete@versión que reutiliza metadatos de registry (timeout de 5 s y caché de 300 s) y advisories, con salida legible y opción --json.
• Plantilla de pre-commit y ejemplo de workflow actualizado en docs/examples/omega-repo-scan.yml.
• Reutiliza los tokens REPO_SCAN (V13). Sin tablas nuevas, salvo que el Check Run deba persistir estado (en ese caso, migración V38 con reversa).
Pruebas: el anti-replay de webhooks existente no se rompe; un PR sin cambios de lockfile no genera ruido; un PR con un paquete nuevo con postinstall hostil falla la política; el comentario no contiene secretos; hay un solo comentario por PR aunque se repita el evento.
Criterios de aceptación: demo completa en el repo omega-demo (PR hostil → comentario → Check Run en rojo → corrección → verde).
D4 · Release v2.3.0 (29 y 30 de diciembre, compartida con Legal)
• Sincronizar versión en los manifiestos de frontend, Tauri y sensor Rust, como en los releases anteriores.
• CHANGELOG y notas en .github/release-notes/v2.3.0.md.
• Fusión limpia de las ramas feat a develop y de develop a main, y tag v2.3.0.
• QA manual con capturas nuevas en docs/qa y actualización de la documentación.
• Actualizar el video demo, la landing y el post de LinkedIn con las capacidades nuevas.
D5 · Distribución y credibilidad (31 de diciembre al 7 de enero)
• Publicar el CLI en npm (nombre y scope por definir, dependencias fijadas, con provenance) y documentar el uso con npx.
• Extraer la Action a un repo propio (omega-scan-action) con action.yml en la raíz, referencia por SHA, README con ejemplo y publicación en el Marketplace.
• Insignia «Escaneado con OMEGA» para README que no revele hallazgos.
• Política de divulgación responsable: nunca publicar hallazgos de proyectos ajenos sin aviso previo.
• Oferta de escaneo gratuito para repos open source a cambio de feedback.
• Medir instalaciones del CLI, ejecuciones de la Action y usuarios activos con la telemetría agregada Zero-PII que ya existe (V25).
D6 · Profundidad (v2.4.0, 15 de enero al 4 de febrero)
1.  Secretos: historial de git y no solo HEAD, más proveedores (pagos, nube, bases de datos, JWT) y detección por entropía con control de falsos positivos. Nunca se guardan valores.
2.  Vulnerabilidades conocidas: consulta a OSV para CVEs además de los advisories de paquetes maliciosos, con un primer filtro de alcance por importación. Verificar las licencias de cada fuente.
3.  Remediación: PRs de corrección automática (fijar acciones por SHA, subir versiones). Opt-in y con permisos de escritura.
4.  Benchmark público y reproducible: incidentes reales de paquetes maliciosos (dataset MAL de OSV) contra repos limpios populares, con precisión, exhaustividad, tasa de falsos positivos y metodología publicada. Reemplaza el 1.00 sintético como cifra de venta.
5.  Procedencia y licencias: señales de provenance y attestations de los registros y revisión de licencias.
6.  Integraciones: Slack, Teams, Jira e issues de GitHub.
D7 · Después
• Extensión de VS Code.
• Hardening de Windows estilo CIS y reglas OWASP que pidió el jurado: verificar primero qué cubre omega/api/owasp_rules.py.
• Mejoras de la GitHub App.
PARTE B — LEGAL («Escudo del Despacho»)
B.1 Diagnóstico
• Base sólida (F0 cerrada, C1 a C8): partes múltiples con normalización única, chequeo de conflictos con control de acceso, límite de tasa y sin oráculo de datos, guard único del perfil LEGAL (403 para otros perfiles, 402 sin plan), beans de seguridad obligatorios, MFA con TOTP de un solo uso y ventana de 15 minutos para informes, protección del último ADMIN, y dossier forense v2 con la ficha del caso.
• También existe aislamiento por despacho y expediente, consentimiento de IA por documento (V19), IA local con Ollama, cuotas, citas obligatorias con abstención y cronología.
• Lo que ve el abogado: un chat con documentos y cinco pestañas (Documentos, Asistente, Cronología, Acceso y Actividad) más exportar dossier. La seguridad existe por debajo pero no se ve ni se vende, y como «copiloto» compite con cualquier chat de documentos.
B.2 Objetivo
Hacer visible y completo el ecosistema de seguridad del despacho, en cinco pilares: proteger la entrada, el expediente, la prueba, al despacho y demostrar cumplimiento.
L1 · Panel de seguridad del expediente (v2.3.0, 26 al 28 de diciembre)
• Backend (nombre propuesto): GET /api/v1/legal/expedientes/{id}/security-summary, solo lectura, protegido por el guard LEGAL y por ExpedienteAuthorizationService.
• Contenido: nivel de aislamiento (despacho y expediente), cantidad de personas con acceso y su nivel (ExpedientePermissionLevel), cobertura de MFA entre los miembros, proveedor de IA activo (local o externo), documentos sin consentimiento de IA, último hash del dossier con su fecha, y últimos eventos de auditoría visibles solo para ADMIN.
• No incluye contenido de documentos, nombres de partes ni valores sensibles.
• Frontend: insignia «Escudo» en el expediente y pestaña «Seguridad». Textos sobrios, sin garantías.
• Sin migración prevista. Si hiciera falta persistir algo, V38 con reversa.
• Pruebas: aislamiento entre tenants (404), comportamiento por rol (ADMIN, ANALYST y CLIENT), ausencia de datos sensibles en respuesta y auditoría, pruebas de interfaz.
• Aceptación: el panel refleja el estado real de un expediente de prueba y las suites siguen en verde.
L2 · Inspección de adjuntos y enlaces (v2.4.0, 8 al 14 de enero)
Basada en la propuesta docs/propuestas/legal_seguridad_despacho.md (Q12).
• Endpoint POST /api/v1/legal/desk-security/inspect-file y reutilización de POST /api/v1/links/verify. Módulo detrás de la bandera seguridad_despacho.
• Procesamiento 100% efímero: en RAM, con PdfSecuritySanitizer, OfficeImageExtractor y ArchiveSecurityValidator. Sin fila en documents, sin texto en document_chunks y sin enviar contenido a proveedores de IA externos. Purga garantizada en finally.
• Resultado: formato real por firma binaria, presencia de macros, JavaScript, enlaces externos o XXE, hash SHA-256 y recomendación práctica en español. Veredicto CLEAN_RULES, SUSPICIOUS o BLOCKED, con el texto obligatorio «sin señales maliciosas detectadas con las reglas actuales; no garantiza ausencia de amenazas desconocidas».
• Auditoría DESK_SECURITY_CHECK_EXECUTED solo con tipo (LINK o FILE), veredicto y hash. Nunca la URL completa ni el nombre del archivo.
• Defensas: validación SSRF estricta de LinkVerifier (IPs privadas, loopback, link-local y esquemas no HTTP/HTTPS), límites de tamaño, protección contra zip bombs y límite de tasa con LegalQuotaService.
• Interfaz: pantalla «Seguridad del despacho» con arrastrar archivo y campo de enlace.
• Pruebas: PDF con JavaScript o Launch, macros de Office, XXE, zip bomb, SSRF, 403 para perfiles no legales, 429 por límite, comprobación de que no se persiste nada.
L3 · Cierre de la ficha del caso, W1 (v2.4.0, 5 al 9 de febrero)
• Validación de caracteres de control en los DTOs.
• Lista configurable de etapas sugeridas por tipo de proceso, permitiendo texto libre.
• Filtros paginados en el listado de expedientes por processType, caseStage, courtName y status, y búsqueda por partes sobre legal_case_parties.normalized_name.
• Auditoría de edición que registre solo los nombres de los campos modificados, sin sus valores.
• Interfaz de filtros y visualización de la ficha en listado y detalle, con pruebas de backend y frontend.
L4 · Conflictos v2 (W2) y dossier v3 (W9) (v2.5.0, 10 al 21 de febrero)
• Endpoints e interfaz para agregar, editar y eliminar partes (CLIENT, COUNTERPARTY y OTHER).
• Constancia de verificación de conflicto consultable y descargable: quién consultó, cuándo y los conteos, sin nombre en claro.
• Ajuste opcional por espacio para la muralla ética, que oculta incluso el conteo de coincidencias restringidas.
• Prueba de rendimiento con dataset sintético amplio e índice pg_trgm condicional si está disponible.
• Dossier PDF y JSON con el listado completo de partes y la constancia de conflictos (esquema omega-dossier-v3 propuesto).
• Migración V38 o posterior, aditiva, con reversa y prueba de Flyway.
L5 · Matriz hechos-pruebas, F3 (v2.5.0, 22 de febrero al 14 de marzo)
• Migración aditiva con reversa: tablas legal_facts, legal_evidence y legal_fact_evidence, con claves compuestas (tenant_id, expediente_id) y columna version para bloqueo optimista.
• API CRUD con permisos por caso (CLIENT sin escritura ni operaciones medidas).
• Alertas orientativas de riesgo de autenticidad por tipo de prueba: sin hash, captura sin metadatos, sin cadena de custodia, copia sin autenticar y fuente sin fecha, con fuente citada y aviso orientativo.
• Vista de huecos: hechos sin prueba y pruebas sin hecho.
• IA opcional para sugerir hechos candidatos desde fragmentos indexados, con cita obligatoria y abstención sin base.
• Exportación de la matriz al dossier PDF y JSON, pestaña «Pruebas» y pruebas completas.
• Comando omega verify-dossier en el CLI para que un tercero verifique la integridad de un dossier exportado.
L6 · Después
• Postura del despacho: SPF, DKIM y DMARC del dominio, correos expuestos en brechas (reutilizando el módulo OSINT defensivo), cobertura de MFA y un puntaje.
• Registro de accesos exportable por caso.
• Kit de cumplimiento de Habeas Data en la interfaz: retención y backups (legal_retencion_y_backups.md), plantillas de DPA y de piloto, y plan de respuesta a incidentes.
• Portal de acceso de clientes (docs/propuestas/legal_acceso_clientes.md) e historial de chat legal (docs/propuestas/historial_chat_legal.md).
• Revisión del celular de los abogados con la verificación de IOC y MVT que ya existe.
• Ampliación a otras áreas de la abogacía, además del litigio.
Pista paralela de validación jurídica (sin código)
Enviar esta semana al abogado conocido las siete preguntas de docs/legal_requisitos_para_validar.md: secreto profesional con proveedores externos de IA; retención y supresión de backups; transferencia internacional de datos; términos de uso; política de tratamiento de datos y rol de encargado frente a responsable; responsabilidad sobre las salidas del asistente y la cronología; y plazos procesales y valor probatorio del dossier. No se cobra el módulo Legal hasta tener respuesta.
8. Criterios de terminado (todas las fases)
• Suites en verde: mvn, npm, vite build, oxlint y pytest del worker.
• Aislamiento entre tenants probado en cada endpoint nuevo.
• Ningún valor sensible (secretos, nombres de partes, contenido de documentos) en logs de auditoría, SARIF, PDF o respuestas.
• Migraciones aditivas con reversa y prueba de Flyway.
• Lenguaje honesto en toda la interfaz y la documentación.
• Documentación actualizada y una captura de QA por fase.
9. Riesgos y qué recortar primero
Riesgos: una sola persona; permisos de la GitHub App; falsos positivos en reglas nuevas, sobre todo las de agentes de IA; choque de números de migración entre ramas; promesas excesivas en marketing; el salto a Node 25; y las dos landings.
Si hay atrasos, recortar en este orden:
1.  De D5: Marketplace e insignia pasan a enero.
2.  De L1: reducir el panel a la insignia y cuatro datos.
3.  De D3: dejar solo el comentario y mover el Check Run a v2.4.0.
4.  De D2: dejar solo las reglas de Unicode oculto y de MCP con ejecución remota.
No se recorta: D1, las pruebas, el release v2.3.0 ni el lenguaje honesto.
10. Pista comercial en paralelo
• Lista de 50 contactos (25 desarrolladores o software houses y 25 abogados o despachos) y 5 a 10 mensajes por día desde el 14 de diciembre.
• Tres publicaciones en LinkedIn: historia del problema, demo en video y resultados con la convocatoria de 10 cupos fundadores.
• Video demo en motion graphics 16:9: los cuadros están renderizados; falta el audio y el montaje final.
• Meta de cierre de año: 10 a 15 usuarios activos y de 1 a 3 pagos del plan fundador, medidos y no estimados.
• Volver a hablar con el socio en enero, con números en la mano.
11. Checklist de arranque
[ ] Confirmar las 7 decisiones de la sección 3.
[ ] Recuperar trabajo local y fijar la línea base.
[ ] Crear feat/dev-escudo y feat/legal-escudo.
[ ] Aceptar los parches de CodeQL y revisar el resto de Dependabot.
[ ] Enviar las 7 preguntas al abogado.
[ ] Crear el repo omega-demo.
[ ] Arrancar D1.