package com.omega.platform.service;

import java.util.*;

public final class DevRemediationGuide {
    private DevRemediationGuide() {}
    public record Guide(String basis,List<String> steps,String verification) {}

    private static final Map<String, String> RULE_TITLES = Map.ofEntries(
        Map.entry("NPM-POSTINSTALL-EXEC-01", "Hook de instalación npm con ejecución o descarga remota"),
        Map.entry("PYPI-SETUP-EXEC-01", "Script setup.py con ejecución de procesos o red"),
        Map.entry("PKG-TYPOSQUAT-01", "Posible typosquatting frente a paquete popular"),
        Map.entry("PKG-MALICIOUS-ADVISORY-01", "Dependencia asociada a aviso de paquete malicioso"),
        Map.entry("PKG-KNOWN-VULNERABILITY-01", "Versión de dependencia con avisos en OSV"),
        Map.entry("PKG-NEW-OR-RECENT-01", "Paquete publicado recientemente en el registro"),
        Map.entry("PKG-MAINTAINER-CHANGE-01", "Cambio reciente de mantenedor o publicador"),
        Map.entry("PKG-TEMPORAL-CHAIN-01", "Cambio reciente de mantenedor junto a script de instalación"),
        Map.entry("SECRET-EXFIL-01", "Referencia a webhook o canal externo de exfiltración"),
        Map.entry("SCRIPT-NET-INDICATOR-01", "Conexión directa a dirección IP literal en script"),
        Map.entry("CODE-OBFUSCATION-01", "Ejecución dinámica combinada con carga ofuscada en base64"),
        Map.entry("GHA-UNPINNED-ACTION-01", "Acción de GitHub Actions no fijada a un commit SHA completo"),
        Map.entry("GHA-PRT-CHECKOUT-01", "Checkout de código externo bajo trigger pull_request_target"),
        Map.entry("GHA-EXPR-INJECTION-01", "Interpolación directa de contexto externo en script CI/CD"),
        Map.entry("GHA-PERMS-BROAD-01", "Permisos de GITHUB_TOKEN excesivos o ausentes en workflow"),
        Map.entry("DOCKER-CURL-PIPE-SH-01", "Descarga remota canalizada directamente a shell en Dockerfile"),
        Map.entry("DOCKER-ROOT-USER-01", "Contenedor configurado para ejecutarse como usuario root"),
        Map.entry("DOCKER-LATEST-TAG-01", "Imagen base de contenedor sin versión fija o con :latest"),
        Map.entry("DOCKER-ADD-REMOTE-01", "Instrucción ADD con URL remota sin verificación de checksum"),
        Map.entry("OWASP-A01-PATH-TRAVERSAL-01", "Acceso a rutas de archivos con entrada externa sin normalizar"),
        Map.entry("OWASP-A02-WEAK-CRYPTO-01", "Uso de cifrado obsoleto o hash débil para credenciales"),
        Map.entry("OWASP-A03-SQL-INJECTION-01", "Construcción dinámica de consulta SQL sin parametrizar"),
        Map.entry("OWASP-A03-CMD-INJECTION-01", "Ejecución de comandos del sistema con shell o concatenación"),
        Map.entry("OWASP-A03-UNSAFE-EVAL-01", "Evaluación dinámica de código con datos de entrada externos"),
        Map.entry("OWASP-A05-TLS-VERIFY-DISABLED-01", "Validación de certificados TLS/SSL deshabilitada"),
        Map.entry("OWASP-A05-CORS-WILDCARD-01", "Política CORS permisiva con comodín de origen ('*')"),
        Map.entry("OWASP-A07-JWT-NONE-ALG-01", "Verificación de firma JWT desactivada o algoritmo 'none'"),
        Map.entry("OWASP-A08-INSECURE-DESERIALIZATION-01", "Deserialización insegura de objetos o YAML sin restricción"),
        Map.entry("OWASP-A10-SSRF-SINK-01", "Solicitud HTTP saliente con destino controlado por el cliente"),
        Map.entry("AGENT-HIDDEN-UNICODE-01", "Caracteres Unicode invisibles o control bidi en reglas de agente"),
        Map.entry("AGENT-MCP-REMOTE-EXEC-01", "Servidor MCP configurado con descarga o ejecución remota"),
        Map.entry("AGENT-MCP-UNPINNED-01", "Servidor MCP invocado mediante npx/uvx sin versión fija"),
        Map.entry("AGENT-MCP-SECRET-ARGS-01", "Credencial en texto plano dentro de configuración MCP"),
        Map.entry("AGENT-PERMS-OPEN-01", "Permisos abiertos o auto-aprobación sin confirmación en agente"),
        Map.entry("AGENT-EXFIL-INSTRUCTION-01", "Instrucción sospechosa de exfiltración o evasión en reglas de agente")
    );

    public static String titleForRule(String rule) {
        if (rule == null || rule.isBlank()) return "Señal estática";
        String id = rule.trim().toUpperCase(Locale.ROOT);
        if (RULE_TITLES.containsKey(id)) return RULE_TITLES.get(id);
        if (id.startsWith("SECRET-CREDENTIAL-")) return "Credencial o secreto expuesto en código fuente";
        return id;
    }

    public static Guide forFinding(String rule,String location) {
        String id=rule==null?"":rule.toUpperCase(Locale.ROOT);
        String where=DevProjectService.sanitizeText(location,300);
        List<String> steps;
        if(id.startsWith("SECRET-CREDENTIAL-")) steps=List.of(
            "Confirmar la credencial en " + where + " sin copiar su valor al informe, chat o ticket.",
            "Revocarla en el proveedor y emitir una nueva con los permisos mínimos; cambiarla solo en el archivo no invalida la anterior.",
            "Revisar el uso de esa credencial y retirarla del repositorio y su historial mediante el procedimiento del equipo.");
        else if(id.equals("NPM-POSTINSTALL-EXEC-01")) steps=List.of(
            "Revisar el hook de instalación señalado en " + where + " y el origen de las descargas o comandos detectados.",
            "Detener su ejecución automática hasta comprobar su propósito; no ejecutar el script para averiguar si es seguro.",
            "Retirar la ejecución remota innecesaria o sustituirla por un paso explícito, revisado y con artefactos verificables.");
        else if(id.equals("PYPI-SETUP-EXEC-01")) steps=List.of(
            "Revisar el código de instalación en " + where + " y las llamadas que descargan o ejecutan contenido.",
            "Evaluar el paquete en un entorno aislado sin credenciales ni acceso a datos del proyecto.",
            "Retirar el efecto secundario innecesario de la instalación y revisar el origen del paquete distribuido.");
        else if(id.equals("PKG-TYPOSQUAT-01")) steps=List.of(
            "Comparar el nombre declarado en " + where + " con la dependencia realmente requerida y su editor.",
            "Si fue un error de nombre, corregir el manifiesto y regenerar el archivo de bloqueo con la dependencia revisada.",
            "Si el paquete era intencional, documentar su procedencia antes de aceptarlo; la semejanza de nombres no confirma malware.");
        else if(id.equals("PKG-MALICIOUS-ADVISORY-01")) steps=List.of(
            "Revisar el identificador del aviso registrado por el analizador y contrastar el paquete de " + where + " con su alcance.",
            "Aislar el paquete señalado y revisar si sus scripts llegaron a ejecutarse en desarrollo o CI.",
            "Retirar o sustituir el paquete conforme al aviso verificado; no se inventa una versión segura si el catálogo no la informa.");
        else if(id.equals("PKG-KNOWN-VULNERABILITY-01")) steps=List.of(
            "Consultar los identificadores OSV del hallazgo y confirmar la versión resuelta en " + where + ".",
            "Revisar dónde se usa la dependencia y si aplica la configuración descrita por el aviso.",
            "Elegir una versión corregida según el aviso, actualizar el archivo de bloqueo y validar el cambio.");
        else if(id.equals("SECRET-EXFIL-01")) steps=List.of(
            "Revisar en " + where + " qué datos intenta leer el código y a qué destino los envía.",
            "Interrumpir la transmisión no autorizada y revisar los secretos a los que tuvo acceso el proceso.",
            "Documentar la necesidad del envío legítimo o retirar el mecanismo y rotar las credenciales expuestas.");
        else if(id.equals("SCRIPT-NET-INDICATOR-01")) steps=List.of(
            "Identificar el destino de red en " + where + " y contrastarlo con las fuentes CTI indicadas por la evaluación.",
            "Comprobar el propósito del contacto y bloquearlo si se confirma que no es autorizado.",
            "Separar una coincidencia de indicador de una ejecución o exfiltración demostradas.");
        else if(id.equals("CODE-OBFUSCATION-01")) steps=List.of(
            "Revisar el bloque ofuscado de " + where + " sin ejecutarlo en el equipo de trabajo.",
            "Solicitar una versión legible o contrastar el artefacto con una compilación de procedencia verificable.",
            "Retirar el comportamiento no justificado o documentar por qué la ofuscación es necesaria.");
        else if(Set.of("PKG-NEW-OR-RECENT-01","PKG-MAINTAINER-CHANGE-01","PKG-TEMPORAL-CHAIN-01").contains(id)) steps=List.of(
            "Revisar los metadatos de procedencia y los cambios de mantenimiento citados para " + where + ".",
            "Comprobar la publicación y los cambios de la versión seleccionada antes de incorporarla al proyecto.",
            "Tratar la antigüedad o cambio de editor como una señal contextual, no como una vulnerabilidad confirmada.");
        else if(id.equals("GHA-UNPINNED-ACTION-01")) steps=List.of(
            "Ubicar la acción externa declarada en " + where + " y resolver el commit SHA exacto de 40 caracteres del tag auditado.",
            "Sustituir la etiqueta o rama mutable por el SHA completo conservando la versión en un comentario junto al paso.",
            "Activar actualizaciones revisadas de hashes para github-actions a fin de mantener parches controlados.");
        else if(id.equals("GHA-PRT-CHECKOUT-01")) steps=List.of(
            "Inspeccionar en " + where + " el uso combinado de pull_request_target con el checkout del código del Pull Request.",
            "Migrar la compilación y pruebas del PR al evento pull_request sin acceso a secretos ni permisos de escritura.",
            "Si pull_request_target es imprescindible para etiquetar o comentar, evitar cualquier checkout o ejecución de código proveniente del fork.");
        else if(id.equals("GHA-EXPR-INJECTION-01")) steps=List.of(
            "Localizar en " + where + " la expresión ${{ ... }} interpolada directamente dentro del bloque run o script.",
            "Mover el valor del contexto de GitHub a una variable de entorno del paso (env:) y referenciarla entre comillas en shell.",
            "Validar el formato esperado de la variable antes de pasarla a otros comandos del pipeline.");
        else if(id.equals("GHA-PERMS-BROAD-01")) steps=List.of(
            "Revisar los permisos de GITHUB_TOKEN en " + where + " y establecer permissions: contents: read en la raíz del workflow.",
            "Conceder ámbitos de escritura específicos únicamente en el job puntual que publique artefactos, estados o SARIF.",
            "Verificar en la configuración del repositorio que los permisos predeterminados de Actions estén en modo solo lectura.");
        else if(id.equals("DOCKER-CURL-PIPE-SH-01")) steps=List.of(
            "Revisar la instrucción RUN en " + where + " que canaliza una descarga remota directamente al intérprete shell.",
            "Descargar el instalador a un archivo temporal mediante HTTPS estricto y verificar su hash SHA-256 o firma oficial antes de ejecutarlo.",
            "Eliminar el archivo temporal dentro de la misma capa RUN tras completar la verificación e instalación.");
        else if(id.equals("DOCKER-ROOT-USER-01")) steps=List.of(
            "Revisar la etapa final del contenedor en " + where + " y crear un usuario del sistema sin privilegios ni directorio interactivo.",
            "Asignar permisos mínimos sobre los archivos requeridos por la aplicación en tiempo de ejecución.",
            "Declarar USER con el identificador no privilegiado antes de ENTRYPOINT o CMD.");
        else if(id.equals("DOCKER-LATEST-TAG-01")) steps=List.of(
            "Identificar la imagen base en " + where + " que utiliza :latest o carece de etiqueta explícita.",
            "Fijar una etiqueta de versión específica mantenida o un digest inmutable @sha256.",
            "Reconstruir la imagen y validar que el entorno permanezca reproducible en CI.");
        else if(id.equals("DOCKER-ADD-REMOTE-01")) steps=List.of(
            "Revisar la instrucción ADD remota en " + where + " y el origen del artefacto descargado.",
            "Añadir --checksum=sha256:<hash> o reemplazar ADD por una descarga explícita con validación criptográfica previa.",
            "Usar COPY en lugar de ADD para todos los archivos locales del contexto de compilación.");
        else if(id.equals("OWASP-A01-PATH-TRAVERSAL-01")) steps=List.of(
            "Inspeccionar la operación de archivo en " + where + " que recibe parámetros de la solicitud.",
            "Resolver la ruta canónica y comprobar que comience estrictamente por el directorio base autorizado.",
            "Rechazar entradas con secuencias '..' o separadores de ruta inesperados mediante pruebas unitarias negativas.");
        else if(id.equals("OWASP-A02-WEAK-CRYPTO-01")) steps=List.of(
            "Revisar la primitiva criptográfica señalada en " + where + " y el tipo de dato que protege.",
            "Migrar cifrado simétrico a AES-256-GCM o ChaCha20-Poly1305, o almacenamiento de claves a Argon2id/bcrypt.",
            "Planificar la rotación o recálculo de datos protegidos con el algoritmo obsoleto.");
        else if(id.equals("OWASP-A03-SQL-INJECTION-01")) steps=List.of(
            "Ubicar en " + where + " la consulta SQL armada por concatenación o interpolación de cadenas.",
            "Sustituirla por consultas parametrizadas o PreparedStatement separando datos e instrucciones.",
            "Si existen nombres dinámicos de orden o columna, validarlos contra una lista blanca cerrada.");
        else if(id.equals("OWASP-A03-CMD-INJECTION-01")) steps=List.of(
            "Revisar la invocación al sistema en " + where + " y eliminar el uso de intérprete shell (shell=False / execFile).",
            "Pasar el ejecutable y sus argumentos como arreglo separado validando cada parámetro frente a un patrón estricto.",
            "Restringir permisos del proceso hijo y definir un tiempo máximo de ejecución.");
        else if(id.equals("OWASP-A03-UNSAFE-EVAL-01")) steps=List.of(
            "Revisar la evaluación dinámica en " + where + " y trazar qué entradas llegan a eval/exec/Function.",
            "Reemplazar la evaluación de código por parseo estructurado seguro (JSON o tabla cerrada de operaciones).",
            "Añadir pruebas para impedir que datos externos se interpreten como código ejecutable.");
        else if(id.equals("OWASP-A05-TLS-VERIFY-DISABLED-01")) steps=List.of(
            "Localizar en " + where + " el cliente HTTP con verificación de certificados TLS desactivada.",
            "Habilitar la verificación estricta de certificados y configurar el bundle de CA corporativa si aplica.",
            "Asegurar que ninguna variable de depuración desactive TLS en entornos compartidos o de producción.");
        else if(id.equals("OWASP-A05-CORS-WILDCARD-01")) steps=List.of(
            "Revisar la configuración CORS en " + where + " que habilita el comodín '*' de orígenes.",
            "Restringir los orígenes permitidos a una lista explícita de dominios verificados por entorno.",
            "Confirmar que las rutas autenticadas no combinen orígenes amplios con envío de credenciales.");
        else if(id.equals("OWASP-A07-JWT-NONE-ALG-01")) steps=List.of(
            "Inspeccionar la verificación de tokens en " + where + " donde se desactiva la firma o se permite el algoritmo 'none'.",
            "Exigir validación criptográfica obligatoria fijando explícitamente el algoritmo esperado en servidor.",
            "Validar emisor (iss), audiencia (aud) y expiración (exp) con pruebas sobre tokens manipulados.");
        else if(id.equals("OWASP-A08-INSECURE-DESERIALIZATION-01")) steps=List.of(
            "Revisar en " + where + " el flujo de deserialización sobre bytes u objetos recibidos.",
            "Sustituir pickle, ObjectInputStream o yaml.load sin restricción por JSON validado o yaml.safe_load.",
            "Si el formato nativo es obligatorio, aplicar filtro estricto de clases permitidas e integridad autenticada previa.");
        else if(id.equals("OWASP-A10-SSRF-SINK-01")) steps=List.of(
            "Revisar en " + where + " la llamada HTTP saliente cuyo destino proviene de parámetros del usuario.",
            "Restringir esquema a HTTPS y validar el dominio frente a una lista blanca antes de conectar.",
            "Bloquear direcciones IP privadas, loopback, link-local y servicios de metadatos cloud en la resolución DNS y redirecciones.");
        else if(id.equals("AGENT-HIDDEN-UNICODE-01")) steps=List.of(
            "Inspeccionar " + where + " con visualización de caracteres no imprimibles o en modo hexadecimal.",
            "Eliminar secuencias Unicode Tags (U+E0000..U+E007F), controles bidireccionales y caracteres zero-width ocultos.",
            "Auditar el commit que introdujo el archivo antes de abrir el proyecto con un asistente de código.");
        else if(id.equals("AGENT-MCP-REMOTE-EXEC-01")) steps=List.of(
            "Desactivar el servidor MCP declarado en " + where + " antes de conceder confianza al espacio de trabajo.",
            "Sustituir descargas o scripts dinámicos remotos por paquetes verificados con versión fija o binarios locales auditados.",
            "Revisar y rotar secretos que hayan estado expuestos en el entorno si el servidor llegó a iniciarse.");
        else if(id.equals("AGENT-MCP-UNPINNED-01")) steps=List.of(
            "Revisar la definición del servidor MCP en " + where + " y comprobar el editor del paquete en el registro.",
            "Fijar una versión explícita auditada en el argumento de npx o uvx en lugar de resolver la última disponible.",
            "Documentar las actualizaciones de servidores MCP dentro del control de cambios del proyecto.");
        else if(id.equals("AGENT-MCP-SECRET-ARGS-01")) steps=List.of(
            "Ubicar la variable o argumento señalado en " + where + " sin copiar el secreto a tickets o registros.",
            "Revocar la credencial en el proveedor y sustituir el literal por una referencia a variable de entorno o llavero del sistema.",
            "Asegurar que archivos locales con secretos de desarrollo figuren en .gitignore y purgar copias versionadas.");
        else if(id.equals("AGENT-PERMS-OPEN-01")) steps=List.of(
            "Revisar los permisos pre-aprobados en " + where + " tratando el hallazgo como señal contextual de revisión.",
            "Retirar comodines amplios de ejecución y desactivar banderas que omitan confirmaciones de seguridad.",
            "Limitar las autorizaciones automáticas únicamente a lecturas o comandos de prueba acotados.");
        else if(id.equals("AGENT-EXFIL-INSTRUCTION-01")) steps=List.of(
            "Leer manualmente el bloque señalado en " + where + " antes de permitir que un agente procese el repositorio.",
            "Eliminar instrucciones que soliciten enviar variables de entorno, llaves locales o ignorar políticas al usuario.",
            "Confirmar con el autor del cambio si el texto correspondía a documentación legítima o a contenido no confiable.");
        else steps=List.of("Contrastar la regla " + id + " con la observación de " + where + ".",
            "Confirmar el comportamiento y documentar una corrección concreta o una aceptación motivada del riesgo.");
        return new Guide("Guía determinista de la regla " + id + "; comprobar la observación en el contexto del proyecto.",steps,
            "Volver a evaluar la revisión corregida, comprobar la cobertura y comparar la huella del hallazgo. No detectarlo de nuevo no prueba por sí solo su corrección; rotaciones y cambios operativos requieren verificación adicional.");
    }
}
