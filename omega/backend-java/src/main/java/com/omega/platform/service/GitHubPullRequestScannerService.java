package com.omega.platform.service;

import com.omega.platform.domain.GitHubAppInstallationEntity;
import com.omega.platform.domain.DevDependencyEntity;
import com.omega.platform.domain.DevFindingEntity;
import com.omega.platform.repository.GitHubAppInstallationRepository;
import com.omega.platform.repository.GitHubRepoDailyUsageRepository;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * Orquesta el análisis estático de Pull Requests (incluidos forks en solo lectura)
 * y publica/actualiza un único comentario saneado por PR.
 * <p>Nota: los semáforos de concurrencia y topes diarios por repositorio operan por instancia.</p>
 */
@Service
public class GitHubPullRequestScannerService {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.omega.platform.billing.CreditService creditService;


    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestScannerService.class);
    public static final String PR_COMMENT_MARKER = "<!-- omega-scan-pr -->";
    public static final int MAX_TARBALL_BYTES = 52_428_800; // 50 MiB
    public static final int MAX_PR_COMMENT_LENGTH = 60_000; // Margen bajo el límite de 65,536 de GitHub
    public static final int MAX_SCANS_PER_REPO_PER_DAY = 20;
    private static final int MAX_CONCURRENT_SCANS_PER_INSTALL = 2;

    private static final Set<String> COLLABORATOR_ASSOCIATIONS = Set.of("OWNER", "MEMBER", "COLLABORATOR");

    private static final Set<String> MANIFEST_FILENAMES = Set.of(
            "package.json",
            "package-lock.json",
            "yarn.lock",
            "pnpm-lock.yaml",
            "setup.py",
            "pyproject.toml",
            "poetry.lock",
            "pom.xml",
            "cargo.toml",
            "cargo.lock",
            "go.mod",
            "go.sum",
            "build.gradle",
            "build.gradle.kts"
    );

    private static final Set<String> DELTA_LOCKFILES = Set.of(
            "package.json", "package-lock.json", "yarn.lock", "pnpm-lock.yaml",
            "pyproject.toml", "poetry.lock", "cargo.toml", "cargo.lock",
            "go.mod", "go.sum", "pom.xml"
    );
    private static final Pattern SHA40_PATTERN = Pattern.compile("^[0-9a-fA-F]{40}$");

    private static final Pattern SECRET_VALUE_PATTERN = Pattern.compile(
            "(omega_scan_[A-Za-z0-9_-]{6,}|gh[pousr]_[A-Za-z0-9_]{8,}|github_pat_[A-Za-z0-9_]{8,}|AKIA[0-9A-Z]{16}|Bearer\\s+[A-Za-z0-9._-]{8,}|-----BEGIN [A-Z ]*PRIVATE KEY-----)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern MARKDOWN_UNSAFE_PATTERN = Pattern.compile("([\\\\`*{}\\[\\]()#+\\-.!|<>])");

    private final GitHubAppInstallationRepository installationRepository;
    private final GitHubApiClient gitHubApiClient;
    private final RestClient forensicWorkerRestClient;
    private final ApiTokenService apiTokenService;
    private final GitHubRepoDailyUsageRepository dailyUsageRepository;
    private final boolean collaboratorsOnly;
    private final int maxScansPerRepoPerDay;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DevPolicyService devPolicyService;

    @Value("${omega.github.check-runs.enabled:${OMEGA_GITHUB_CHECK_RUNS_ENABLED:false}}")
    private boolean checkRunsFeatureEnabled;
    private final ConcurrentHashMap<String, CompletableFuture<Void>> activePrScans = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Semaphore> installSemaphores = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicInteger> fallbackDailyCounters = new ConcurrentHashMap<>();

    public GitHubPullRequestScannerService(
            GitHubAppInstallationRepository installationRepository,
            GitHubApiClient gitHubApiClient,
            @Qualifier("forensicWorkerRestClient") ObjectProvider<RestClient> forensicWorkerRestClientProvider,
            ObjectProvider<ApiTokenService> apiTokenServiceProvider,
            ObjectProvider<GitHubRepoDailyUsageRepository> dailyUsageRepoProvider,
            @Value("${omega.github.collaborators-only:true}") boolean collaboratorsOnly,
            @Value("${omega.github.max-scans-per-repo-per-day:" + MAX_SCANS_PER_REPO_PER_DAY + "}") int maxScansPerRepoPerDay
    ) {
        this.installationRepository = installationRepository;
        this.gitHubApiClient = gitHubApiClient;
        this.forensicWorkerRestClient = forensicWorkerRestClientProvider.getIfAvailable();
        this.apiTokenService = apiTokenServiceProvider.getIfAvailable();
        this.dailyUsageRepository = dailyUsageRepoProvider != null ? dailyUsageRepoProvider.getIfAvailable() : null;
        this.collaboratorsOnly = collaboratorsOnly;
        this.maxScansPerRepoPerDay = Math.max(1, maxScansPerRepoPerDay);
    }

    public boolean checkRunsEnabled() {
        return checkRunsFeatureEnabled;
    }

    public CompletableFuture<Void> submitPullRequestWebhook(long installationId, Map<String, Object> payload) {
        String action = String.valueOf(payload.getOrDefault("action", ""));
        if (!Set.of("opened", "synchronize", "reopened").contains(action)) {
            return CompletableFuture.completedFuture(null);
        }
        if (!(payload.get("pull_request") instanceof Map<?, ?> prMap)
                || !(payload.get("repository") instanceof Map<?, ?> repoMap)) {
            return CompletableFuture.completedFuture(null);
        }
        String repoFullName = String.valueOf(repoMap.get("full_name"));
        int prNumber = prMap.get("number") instanceof Number n ? n.intValue() : 0;
        String headSha = prMap.get("head") instanceof Map<?, ?> headMap
                ? String.valueOf(headMap.get("sha"))
                : "";
        String baseSha = prMap.get("base") instanceof Map<?, ?> baseMap
                ? String.valueOf(baseMap.get("sha"))
                : "";
        String authorAssoc = prMap.get("author_association") instanceof String assoc ? assoc : "";
        if (repoFullName.isBlank() || prNumber <= 0 || headSha.isBlank()) {
            return CompletableFuture.completedFuture(null);
        }

        String prKey = installationId + ":" + repoFullName + "#" + prNumber;
        CompletableFuture<Void> future = activePrScans.compute(prKey, (key, previous) ->
                (previous == null ? CompletableFuture.completedFuture(null) : previous.handle((result, error) -> null))
                        .thenRunAsync(() -> scanPullRequest(
                                installationId, repoFullName, prNumber, headSha, baseSha, authorAssoc, true)));
        future.whenComplete((result, error) -> activePrScans.remove(prKey, future));
        return future;
    }

    public void executePullRequestScan(
            long installationId,
            String repoFullName,
            int prNumber,
            String headSha,
            String authorAssociation
    ) {
        executePullRequestScan(installationId, repoFullName, prNumber, headSha, null, authorAssociation);
    }

    public void executePullRequestScan(
            long installationId,
            String repoFullName,
            int prNumber,
            String headSha,
            String baseSha,
            String authorAssociation
    ) {
        scanPullRequest(installationId, repoFullName, prNumber, headSha, baseSha, authorAssociation, false);
    }

    private void scanPullRequest(
            long installationId, String repoFullName, int prNumber, String headSha, String baseSha,
            String authorAssociation, boolean fromWebhook
    ) {
        Optional<GitHubAppInstallationEntity> installOpt = installationRepository.findByInstallationId(installationId);
        if (installOpt.isEmpty() || installOpt.get().getSuspendedAt() != null) {
            return;
        }
        GitHubAppInstallationEntity install = installOpt.get();
        Semaphore sem = installSemaphores.computeIfAbsent(
                installationId,
                ignored -> new Semaphore(MAX_CONCURRENT_SCANS_PER_INSTALL)
        );
        if (!sem.tryAcquire()) {
            log.warn("Límite de concurrencia alcanzado para instalación {}", installationId);
            if (fromWebhook) {
                throw new IllegalStateException("Instalación ocupada");
            }
            return;
        }

        boolean reservedDaily = false;
        boolean reservedMonthly = false;
        boolean scanCompleted = false;
        try {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            String installationToken = gitHubApiClient.createInstallationAccessToken(installationId);

            List<String> changedFiles = gitHubApiClient.listPullRequestFiles(installationToken, repoFullName, prNumber);
            if (!shouldScanChangedFiles(changedFiles)) {
                return;
            }

            if (collaboratorsOnly && !COLLABORATOR_ASSOCIATIONS.contains(String.valueOf(authorAssociation).toUpperCase())) {
                gitHubApiClient.upsertPullRequestComment(
                        installationToken,
                        repoFullName,
                        prNumber,
                        PR_COMMENT_MARKER,
                        buildNoticeComment("Escaneo automático omitido: requiere aprobación de un colaborador del repositorio.")
                );
                return;
            }

            reservedDaily = tryAcquireDailyRepoSlot(repoFullName);
            if (!reservedDaily) {
                gitHubApiClient.upsertPullRequestComment(
                        installationToken,
                        repoFullName,
                        prNumber,
                        PR_COMMENT_MARKER,
                        buildNoticeComment("Cuota diaria de escaneos OMEGA alcanzada para este repositorio; análisis omitido sin bloquear el PR.")
                );
                return;
            }

            if (apiTokenService != null) {
                reservedMonthly = apiTokenService.tryReserveMonthlyScanQuota(install.getTenantId());
                if (!reservedMonthly) {
                    gitHubApiClient.upsertPullRequestComment(
                            installationToken,
                            repoFullName,
                            prNumber,
                            PR_COMMENT_MARKER,
                            buildNoticeComment("Cuota mensual de escaneos OMEGA alcanzada para el plan del tenant; análisis omitido sin bloquear el PR.")
                    );
                    return;
                }
            }

            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            byte[] tarball = gitHubApiClient.downloadTarballBounded(
                    installationToken, repoFullName, headSha, MAX_TARBALL_BYTES);
            if (Thread.currentThread().isInterrupted()) {
                return;
            }

            UUID tenantId = install.getTenantId();
            boolean deltaRequested = baseSha != null && hasDependencyLockfileChanges(changedFiles);
            Map<String, Object> delta = deltaRequested
                    ? computeDependencyDelta(tenantId, installationToken, repoFullName, baseSha, headSha, tarball)
                    : null;
            Map<String, Object> scanResult = deltaRequested ? delta : sendTarballToWorker(tenantId.toString(), tarball);
            if (Thread.currentThread().isInterrupted()) {
                return;
            }

            scanCompleted = true;
            DevPolicyService.PolicyEvaluationResult policy = delta != null && devPolicyService != null
                    ? evaluateDelta(tenantId, delta) : null;
            if (policy != null) {
                scanResult = new java.util.HashMap<>(scanResult);
                scanResult.put("policy_evaluation", Map.of(
                        "status", policy.status(), "fail_on_severity", policy.failOnSeverity()));
            }
            String commentBody = buildPullRequestComment(scanResult, delta);
            gitHubApiClient.upsertPullRequestComment(
                    installationToken, repoFullName, prNumber, PR_COMMENT_MARKER, commentBody);
            if (policy != null && checkRunsFeatureEnabled && gitHubApiClient.installationCanWriteChecks(installationId)) {
                boolean incomplete = delta.get("limitations") instanceof List<?> limitations && !limitations.isEmpty();
                String conclusion = policy.shouldFailPipeline() ? "failure"
                        : "PASS".equals(policy.status()) && !incomplete ? "success" : "neutral";
                gitHubApiClient.createCompletedCheckRun(
                        installationToken, repoFullName, headSha, conclusion, "Revisión de dependencias", commentBody);
            }
        } catch (Exception ex) {
            log.warn("Fallo en escaneo de PR {}#{}: {}", repoFullName, prNumber, ex.getClass().getSimpleName());
            if (fromWebhook) {
                if (scanCompleted) throw new PublicationFailure(ex);
                throw new IllegalStateException("El escaneo de PR falló", ex);
            }
        } finally {
            if (!scanCompleted) {
                if (reservedMonthly && apiTokenService != null) {
                    apiTokenService.releaseMonthlyScanQuota(install.getTenantId());
                }
                if (reservedDaily) {
                    releaseDailyRepoSlot(repoFullName);
                }
            }
            sem.release();
        }
    }

    static final class PublicationFailure extends IllegalStateException {
        PublicationFailure(Exception cause) {
            super("El escaneo terminó pero falló la publicación en GitHub", cause);
        }
    }

    private boolean tryAcquireDailyRepoSlot(String repoFullName) {
        if (dailyUsageRepository != null) {
            return dailyUsageRepository.tryReserveDailySlot(repoFullName, maxScansPerRepoPerDay);
        }
        String key = LocalDate.now(ZoneOffset.UTC) + ":" + repoFullName.toLowerCase();
        AtomicInteger counter = fallbackDailyCounters.computeIfAbsent(key, ignored -> new AtomicInteger(0));
        while (true) {
            int current = counter.get();
            if (current >= maxScansPerRepoPerDay) {
                return false;
            }
            if (counter.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    private void releaseDailyRepoSlot(String repoFullName) {
        if (dailyUsageRepository != null) {
            dailyUsageRepository.releaseDailySlot(repoFullName);
            return;
        }
        String key = LocalDate.now(ZoneOffset.UTC) + ":" + repoFullName.toLowerCase();
        AtomicInteger counter = fallbackDailyCounters.get(key);
        if (counter != null) {
            counter.updateAndGet(v -> Math.max(0, v - 1));
        }
    }

    public static boolean hasDependencyLockfileChanges(List<String> changedFiles) {
        if (changedFiles == null) {
            return false;
        }
        for (String rawPath : changedFiles) {
            if (rawPath == null) continue;
            String lower = rawPath.trim().toLowerCase().replace("\\", "/");
            String name = lower.contains("/") ? lower.substring(lower.lastIndexOf('/') + 1) : lower;
            if (DELTA_LOCKFILES.contains(name) || (name.startsWith("requirements") && name.endsWith(".txt"))) {
                return true;
            }
        }
        return false;
    }

    public static boolean shouldScanChangedFiles(List<String> changedFiles) {
        if (changedFiles == null || changedFiles.isEmpty()) {
            return false;
        }
        for (String rawPath : changedFiles) {
            if (rawPath == null) {
                continue;
            }
            String lower = rawPath.trim().toLowerCase().replace("\\", "/");
            String name = lower.contains("/") ? lower.substring(lower.lastIndexOf('/') + 1) : lower;
            if (MANIFEST_FILENAMES.contains(name)) {
                return true;
            }
            if (name.startsWith("requirements") && name.endsWith(".txt")) {
                return true;
            }
            if (lower.startsWith(".github/workflows/") && (lower.endsWith(".yml") || lower.endsWith(".yaml"))) {
                return true;
            }
            if (name.equals("dockerfile") || name.startsWith("dockerfile.") || name.endsWith(".dockerfile")
                    || Set.of("agents.md", "claude.md", ".cursorrules", "copilot-instructions.md",
                            ".mcp.json", "mcp.json", "settings.json", "settings.local.json").contains(name)
                    || lower.contains(".cursor/rules/")) {
                return true;
            }
        }
        return false;
    }

    public static String redactAndSanitizeUntrusted(String raw, int maxLen) {
        if (raw == null) {
            return "";
        }
        String noCtrl = raw.replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim();
        String noHtmlComments = noCtrl.replace("<!--", " ").replace("-->", " ").replace("@", "(at)");
        String marker = "OMEGAREDACTMARKER";
        String redacted = SECRET_VALUE_PATTERN.matcher(noHtmlComments)
                .replaceAll(marker).replaceAll("(?i)[a-z][a-z0-9+.-]*://\\S+", marker);
        String escaped = MARKDOWN_UNSAFE_PATTERN.matcher(redacted).replaceAll("\\\\$1");
        String restored = escaped.replace(marker, "[REDACTED_SECRET]");
        if (restored.length() > maxLen) {
            return restored.substring(0, maxLen - 3) + "...";
        }
        return restored;
    }

    private static String[] splitFileAndLine(String rawLocation) {
        String loc = rawLocation != null ? rawLocation.trim() : "repository-root";
        String line = "-";
        int colon = loc.lastIndexOf(':');
        if (colon > 0 && colon < loc.length() - 1) {
            String suffix = loc.substring(colon + 1);
            if (suffix.chars().allMatch(Character::isDigit)) {
                line = suffix;
                loc = loc.substring(0, colon);
            }
        }
        return new String[] {redactAndSanitizeUntrusted(loc, 180), line};
    }

    public static String buildNoticeComment(String noticeText) {
        return PR_COMMENT_MARKER
                + "\n### OMEGA Repo Scanner (Solo lectura)\n- "
                + redactAndSanitizeUntrusted(noticeText, 400)
                + "\n";
    }

    @SuppressWarnings("unchecked")
    public static String buildPullRequestComment(Map<String, Object> scanResult) {
        return buildPullRequestComment(scanResult, null);
    }

    @SuppressWarnings("unchecked")
    static String buildPullRequestComment(Map<String, Object> scanResult, Map<String, Object> delta) {
        int score = scanResult.get("score") instanceof Number n ? n.intValue() : 0;
        List<Map<String, Object>> findings = scanResult.get("findings") instanceof List<?> list
                ? (List<Map<String, Object>>) list
                : List.of();
        String notice = redactAndSanitizeUntrusted(
                String.valueOf(scanResult.getOrDefault(
                        "zero_retention_notice",
                        "Análisis estático en RAM/tmpfs; contenido purgado al finalizar.")),
                200
        );

        // Lista permitida estricta: solo regla, severidad, archivo y línea (NUNCA fragmentos de evidencia)
        StringBuilder sb = new StringBuilder();
        sb.append(PR_COMMENT_MARKER).append("\n");
        sb.append("### OMEGA Repo Scanner (Solo lectura)\n");
        sb.append("- **Puntaje compuesto:** `").append(score).append("/100`\n");
        if (scanResult.get("policy_evaluation") instanceof Map<?, ?> policyEval) {
            Object rawPolStatus = policyEval.get("status") != null ? policyEval.get("status") : "PASS";
            Object rawPolThreshold = policyEval.get("fail_on_severity") != null ? policyEval.get("fail_on_severity") : "HIGH";
            String polStatus = redactAndSanitizeUntrusted(String.valueOf(rawPolStatus), 20);
            String polThreshold = redactAndSanitizeUntrusted(String.valueOf(rawPolThreshold), 20);
            sb.append("- **Política del tenant:** `").append(polStatus).append("` (umbral `").append(polThreshold).append("`)\n");
        }
        if (delta != null) {
            if (delta.get("limitations") instanceof List<?> limitations && !limitations.isEmpty()) {
                sb.append("- **Cobertura:** Quedaron consultas externas pendientes.\n");
            }
            appendDependencyChanges(sb, delta);
        }
        if (findings.isEmpty()) {
            sb.append("- **Estado:** Sin señales detectadas con las reglas actuales.\n");
        } else {
            sb.append("- **Señales detectadas:** ").append(findings.size()).append("\n\n");
            sb.append("| Severidad | Regla | Archivo | Línea |\n");
            sb.append("|---|---|---|---|\n");
            for (int i = 0; i < Math.min(findings.size(), 100); i++) {
                Map<String, Object> f = findings.get(i);
                String sev = redactAndSanitizeUntrusted(String.valueOf(f.getOrDefault("severity", "MEDIUM")), 20);
                String rule = redactAndSanitizeUntrusted(String.valueOf(f.getOrDefault("rule_id", "OMEGA-RULE")), 80);
                String[] fileAndLine = splitFileAndLine(String.valueOf(f.getOrDefault("location", "repository-root")));
                String row = "| " + sev + " | `" + rule + "` | `" + fileAndLine[0] + "` | " + fileAndLine[1] + " |\n";
                if (sb.length() + row.length() + 260 > MAX_PR_COMMENT_LENGTH) {
                    sb.append("\n_Lista truncada para respetar el límite de longitud de comentarios de GitHub._\n");
                    break;
                }
                sb.append(row);
            }
        }
        sb.append("\n_").append(notice).append("_\n");
        return sb.toString();
    }

    private static void appendDependencyChanges(StringBuilder sb, Map<String, Object> delta) {
        sb.append("\n| Cambio | Paquete | Versión anterior | Versión actual | Severidad |\n")
                .append("|---|---|---|---|---|\n");
        var findings = deltaRows(delta, "findings");
        int displayed = 0;
        for (var change : List.of(Map.entry("added", "Añadido"), Map.entry("updated", "Actualizado"),
                Map.entry("removed", "Eliminado"))) {
            List<Map<?, ?>> entries = deltaRows(delta, change.getKey());
            for (var entry : entries.stream().limit(15).toList()) {
                sb.append("| ").append(change.getValue()).append(" | ")
                        .append(redactAndSanitizeUntrusted(field(entry, "ecosystem") + ":" + field(entry, "name"), 160))
                        .append(" | ").append(redactAndSanitizeUntrusted(field(entry, "previous_version"), 80))
                        .append(" | ").append(redactAndSanitizeUntrusted(field(entry, "version"), 80))
                        .append(" | ").append("removed".equals(change.getKey()) ? "—" : dependencySeverity(entry, findings))
                        .append(" |\n");
                displayed++;
            }
            if (entries.size() > 15) {
                sb.append("| ").append(change.getValue()).append(" | ")
                        .append(entries.size() - 15).append(" cambios adicionales | | | |\n");
            }
        }
        if (displayed == 0) {
            sb.append("| Sin cambios de dependencias | | | | |\n");
        }
        sb.append("\n");
    }

    private static String dependencySeverity(Map<?, ?> dependency, List<Map<?, ?>> findings) {
        String coordinate = field(dependency, "manifest_path") + ":" + field(dependency, "name");
        String versioned = coordinate + "@" + field(dependency, "version");
        for (String severity : List.of("CRITICAL", "HIGH", "MEDIUM", "LOW")) {
            for (var finding : findings) {
                String location = field(finding, "location");
                if (severity.equals(field(finding, "severity"))
                        && (location.equals(coordinate) || location.equals(versioned))) {
                    return severity;
                }
            }
        }
        return "—";
    }

    private DevPolicyService.PolicyEvaluationResult evaluateDelta(UUID tenantId, Map<String, Object> delta) {
        var findings = deltaRows(delta, "findings").stream().map(finding -> new DevFindingEntity(
                tenantId, null, null, "", field(finding, "rule_id"), "static", field(finding, "severity"),
                "", field(finding, "location"), "", 0)).toList();
        var dependencies = new ArrayList<DevDependencyEntity>();
        for (String change : List.of("added", "updated")) {
            for (var entry : deltaRows(delta, change)) {
                dependencies.add(new DevDependencyEntity(tenantId, null, null, field(entry, "ecosystem"),
                        field(entry, "name"), field(entry, "version"), "", field(entry, "manifest_path"), false));
            }
        }
        return devPolicyService.evaluateScan(tenantId, null, findings, dependencies);
    }

    private static List<Map<?, ?>> deltaRows(Map<String, Object> delta, String key) {
        List<Map<?, ?>> rows = new ArrayList<>();
        if (delta.get(key) instanceof List<?> values) {
            for (Object value : values) {
                if (value instanceof Map<?, ?> row) rows.add(row);
            }
        }
        return rows;
    }

    private static String field(Map<?, ?> row, String key) {
        return row.get(key) instanceof String value ? value : "";
    }

    private Map<String, Object> computeDependencyDelta(
            UUID tenantId, String installationToken, String repoFullName, String baseSha, String headSha, byte[] head) {
        if (forensicWorkerRestClient == null || !SHA40_PATTERN.matcher(baseSha).matches()) {
            throw new IllegalArgumentException("No se pudo obtener el snapshot base del PR");
        }
        String mergeBase = gitHubApiClient.pullRequestMergeBase(installationToken, repoFullName, baseSha, headSha);
        byte[] base = gitHubApiClient.downloadTarballBounded(
                installationToken, repoFullName, mergeBase, MAX_TARBALL_BYTES);
        if (creditService != null && creditService.enforced()) {
            return creditService.execute(tenantId, null, com.omega.platform.billing.CreditOperation.REPO_SCAN,
                    com.omega.platform.billing.CreditOperation.repositoryCredits(head.length),
                    () -> sendDependencyDeltaToWorker(tenantId, base, head));
        }
        return sendDependencyDeltaToWorker(tenantId, base, head);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> sendDependencyDeltaToWorker(UUID tenantId, byte[] base, byte[] head) {
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("base_file", archivePart("base.tar.gz", base));
        body.add("head_file", archivePart("head.tar.gz", head));
        Map<String, Object> delta = forensicWorkerRestClient.post()
                .uri("/api/repo/pr-delta")
                .header("X-Tenant-Id", tenantId.toString())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .retrieve()
                .body(Map.class);
        if (delta == null || !(delta.get("findings") instanceof List<?>)) {
            throw new IllegalStateException("El worker no devolvió el delta de dependencias");
        }
        return delta;
    }

    private static ByteArrayResource archivePart(String filename, byte[] bytes) {
        return new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
    }

    @SuppressWarnings("unchecked")
    protected Map<String, Object> sendTarballToWorker(String tenantId, byte[] tarballBytes) {
        if (creditService == null || !creditService.enforced()) return sendTarballToWorkerUnmetered(tenantId, tarballBytes);
        return creditService.execute(java.util.UUID.fromString(tenantId), null, com.omega.platform.billing.CreditOperation.REPO_SCAN,
                com.omega.platform.billing.CreditOperation.repositoryCredits(tarballBytes.length), () -> sendTarballToWorkerUnmetered(tenantId, tarballBytes));
    }

    protected Map<String, Object> sendTarballToWorkerUnmetered(String tenantId, byte[] tarballBytes) {
        if (forensicWorkerRestClient == null) {
            throw new IllegalStateException("forensicWorkerRestClient no disponible");
        }
        var body = new LinkedMultiValueMap<String, Object>();
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentDisposition(ContentDisposition.formData().name("file").filename("pr.tar.gz").build());
        partHeaders.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        body.add("file", new HttpEntity<>(new ByteArrayResource(tarballBytes) {
            @Override
            public String getFilename() {
                return "pr.tar.gz";
            }
        }, partHeaders));

        return forensicWorkerRestClient.post()
                .uri("/api/repo/scan")
                .header("X-Tenant-Id", tenantId)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .retrieve()
                .body(Map.class);
    }
}
