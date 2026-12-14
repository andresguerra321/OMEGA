package com.omega.platform.service;

import io.jsonwebtoken.Jwts;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Cliente HTTP para GitHub App (solo lectura + comentario único en PR opcional).
 */
public interface GitHubApiClient {

    Set<String> ALLOWED_TARBALL_HOSTS = Set.of("api.github.com", "codeload.github.com");

    boolean userHasInstallationAccess(String userAccessToken, long installationId);
    Optional<String> userInstallationAccount(String userAccessToken, long installationId);

    String createInstallationAccessToken(long installationId);

    List<String> listPullRequestFiles(String installationToken, String repoFullName, int prNumber);

    byte[] downloadTarballBounded(String installationToken, String repoFullName, String refSha, int maxBytes);

    void upsertPullRequestComment(
            String installationToken,
            String repoFullName,
            int prNumber,
            String marker,
            String bodyMarkdown
    );

    /**
     * Opt-in de Check Runs: solo es verdadero si la instalación concedió explícitamente {@code checks: write}
     * en GitHub. Por defecto (y ante cualquier error) la App permanece en solo lectura.
     */
    default boolean installationCanWriteChecks(long installationId) {
        return false;
    }

    default String pullRequestMergeBase(String installationToken, String repoFullName, String baseSha, String headSha) {
        return baseSha;
    }

    default void createCompletedCheckRun(
            String installationToken,
            String repoFullName,
            String headSha,
            String conclusion,
            String title,
            String summaryMarkdown
    ) {
        throw new UnsupportedOperationException("Check Runs no soportados por este cliente");
    }

    @Component
    class DefaultGitHubApiClient implements GitHubApiClient {

        private final String appId;
        private final String appPrivateKeyPem;
        private final String expectedBotLogin;
        private final RestClient restClient = RestClient.builder()
                .baseUrl("https://api.github.com")
                .requestFactory(apiRequestFactory())
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .defaultHeader(HttpHeaders.USER_AGENT, "OMEGA-Security-Platform/2.0.9")
                .build();
        private final HttpClient noRedirectClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        private static JdkClientHttpRequestFactory apiRequestFactory() {
            var factory = new JdkClientHttpRequestFactory(
                    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
            factory.setReadTimeout(Duration.ofSeconds(15));
            return factory;
        }

        public DefaultGitHubApiClient(
                @Value("${OMEGA_GITHUB_APP_ID:}") String appId,
                @Value("${OMEGA_GITHUB_APP_PRIVATE_KEY:}") String appPrivateKeyPem,
                @Value("${OMEGA_GITHUB_APP_BOT_LOGIN:}") String expectedBotLogin
        ) {
            this.appId = appId != null ? appId.trim() : "";
            this.appPrivateKeyPem = appPrivateKeyPem != null ? appPrivateKeyPem.trim() : "";
            this.expectedBotLogin = expectedBotLogin != null ? expectedBotLogin.trim() : "";
        }

        @Override
        @SuppressWarnings("unchecked")
        public boolean userHasInstallationAccess(String userAccessToken, long installationId) {
            return userInstallation(userAccessToken, installationId).isPresent();
        }

        @Override
        public Optional<String> userInstallationAccount(String userAccessToken, long installationId) {
            return userInstallation(userAccessToken, installationId)
                    .map(installation -> installation.get("account"))
                    .filter(Map.class::isInstance)
                    .map(account -> ((Map<?, ?>) account).get("login"))
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .filter(login -> !login.isBlank());
        }

        private Optional<Map<?, ?>> userInstallation(String userAccessToken, long installationId) {
            if (userAccessToken == null || userAccessToken.isBlank()) {
                return Optional.empty();
            }
            for (int page = 1; ; page++) {
                Map<?, ?> body = restClient.get()
                        .uri("/user/installations?per_page=100&page={page}", page)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userAccessToken.trim())
                        .retrieve()
                        .body(Map.class);
                if (body == null || !(body.get("installations") instanceof List<?> installations)) {
                    return Optional.empty();
                }
                for (Object item : installations) {
                    if (item instanceof Map<?, ?> map && map.get("id") instanceof Number num && num.longValue() == installationId) {
                        return Optional.of(map);
                    }
                }
                if (installations.size() < 100 || (body.get("total_count") instanceof Number total && page * 100L >= total.longValue())) {
                    return Optional.empty();
                }
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        public String createInstallationAccessToken(long installationId) {
            if (appId.isBlank() || appPrivateKeyPem.isBlank()) {
                throw new IllegalStateException("OMEGA_GITHUB_APP_ID o OMEGA_GITHUB_APP_PRIVATE_KEY no configurados");
            }
            String appJwt = buildShortLivedAppJwt(appId, parsePkcs8PrivateKey(appPrivateKeyPem));
            Map<String, Object> resp = restClient.post()
                    .uri("/app/installations/{id}/access_tokens", installationId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + appJwt)
                    .retrieve()
                    .body(Map.class);
            if (resp == null || !(resp.get("token") instanceof String token) || token.isBlank()) {
                throw new IllegalStateException("GitHub no devolvió token de instalación");
            }
            return token;
        }

        @Override
        @SuppressWarnings("unchecked")
        public List<String> listPullRequestFiles(String installationToken, String repoFullName, int prNumber) {
            List<String> names = new ArrayList<>();
            for (int page = 1; page <= 30; page++) {
                String path = repositoryPath(repoFullName) + "/pulls/{pr}/files?per_page=100";
                List<Map<String, Object>> files = restClient.get()
                        .uri(page == 1 ? path : path + "&page=" + page, prNumber)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
                        .retrieve()
                        .body(List.class);
                if (files == null) break;
                for (Map<String, Object> item : files) {
                    if (item.get("filename") instanceof String fn) names.add(fn);
                    if (item.get("previous_filename") instanceof String fn) names.add(fn);
                }
                if (files.size() < 100) break;
            }
            return names;
        }

        private static final java.util.regex.Pattern SAFE_REF_SHA_PATTERN =
                java.util.regex.Pattern.compile("^[0-9a-fA-F]{40}$");

        @Override
        public String pullRequestMergeBase(String installationToken, String repoFullName, String baseSha, String headSha) {
            if (!SAFE_REF_SHA_PATTERN.matcher(baseSha).matches() || !SAFE_REF_SHA_PATTERN.matcher(headSha).matches()) {
                throw new IllegalArgumentException("SHA inválido para comparar el PR");
            }
            Map<?, ?> comparison = restClient.get()
                    .uri(repositoryPath(repoFullName) + "/compare/{base}...{head}?per_page=1", baseSha, headSha)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
                    .retrieve()
                    .body(Map.class);
            if (comparison != null && comparison.get("merge_base_commit") instanceof Map<?, ?> commit
                    && commit.get("sha") instanceof String sha && SAFE_REF_SHA_PATTERN.matcher(sha).matches()) {
                return sha;
            }
            throw new IllegalStateException("GitHub no devolvió el ancestro común del PR");
        }

        @Override
        public byte[] downloadTarballBounded(
                String installationToken,
                String repoFullName,
                String refSha,
                int maxBytes
        ) {
            if (refSha == null || !SAFE_REF_SHA_PATTERN.matcher(refSha).matches()) {
                throw new IllegalArgumentException("refSha inválido: se requiere un commit SHA-1 hexadecimal de 40 caracteres");
            }
            URI currentUri = URI.create("https://api.github.com" + repositoryPath(repoFullName) + "/tarball/" + refSha);
            for (int hop = 0; hop <= 2; hop++) {
                validateAllowedTarballUri(currentUri);
                HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(currentUri)
                        .timeout(Duration.ofSeconds(30))
                        .header(HttpHeaders.USER_AGENT, "OMEGA-Security-Platform/2.0.9")
                        .GET();
                if ("api.github.com".equalsIgnoreCase(currentUri.getHost())) {
                    reqBuilder.header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken);
                    reqBuilder.header(HttpHeaders.ACCEPT, "application/vnd.github+json");
                }
                try {
                    HttpResponse<InputStream> resp = noRedirectClient.send(
                            reqBuilder.build(),
                            HttpResponse.BodyHandlers.ofInputStream()
                    );
                    int status = resp.statusCode();
                    if (status >= 300 && status < 400) {
                        String loc = resp.headers().firstValue("Location").orElse("");
                        resp.body().close();
                        if (loc.isBlank()) {
                            throw new IllegalStateException("Redirección sin cabecera Location");
                        }
                        currentUri = currentUri.resolve(loc);
                        continue;
                    }
                    if (status < 200 || status >= 300) {
                        resp.body().close();
                        throw new IllegalStateException("Error descargando tarball de GitHub (HTTP " + status + ")");
                    }
                    try (InputStream is = resp.body()) {
                        byte[] bytes = is.readNBytes(maxBytes + 1);
                        if (bytes.length > maxBytes) {
                            throw new IllegalArgumentException("El tarball supera el límite permitido (" + maxBytes + " bytes)");
                        }
                        return bytes;
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Descarga de tarball interrumpida", ex);
                } catch (IOException ex) {
                    throw new IllegalStateException("Fallo de red descargando tarball", ex);
                }
            }
            throw new IllegalStateException("Demasiadas redirecciones descargando tarball");
        }

        @Override
        @SuppressWarnings("unchecked")
        public void upsertPullRequestComment(
                String installationToken,
                String repoFullName,
                int prNumber,
                String marker,
                String bodyMarkdown
        ) {
            if (expectedBotLogin.isBlank()) {
                throw new IllegalStateException("OMEGA_GITHUB_APP_BOT_LOGIN no configurado; filtro de comentario falla cerrado");
            }
            Long existingId = null;
            String commentsPath = repositoryPath(repoFullName) + "/issues/{pr}/comments";
            for (int page = 1; existingId == null; page++) {
                String query = page == 1 ? "?per_page=100" : "?per_page=100&page=" + page;
                List<Map<String, Object>> comments = restClient.get()
                        .uri(commentsPath + query, prNumber)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
                        .retrieve()
                        .body(List.class);
                if (comments == null) break;
                for (Map<String, Object> c : comments) {
                    if (c.get("body") instanceof String b && b.contains(marker) && c.get("id") instanceof Number n) {
                        String authorLogin = c.get("user") instanceof Map<?, ?> u && u.get("login") instanceof String l
                                ? l.trim()
                                : "";
                        if (!expectedBotLogin.equalsIgnoreCase(authorLogin)) {
                            continue;
                        }
                        existingId = n.longValue();
                        break;
                    }
                }
                if (comments.size() < 100) break;
            }

            if (existingId != null) {
                restClient.patch()
                        .uri(repositoryPath(repoFullName) + "/issues/comments/{commentId}", existingId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("body", bodyMarkdown))
                        .retrieve()
                        .toBodilessEntity();
            } else {
                restClient.post()
                        .uri(commentsPath, prNumber)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("body", bodyMarkdown))
                        .retrieve()
                        .toBodilessEntity();
            }
        }

        @Override
        public boolean installationCanWriteChecks(long installationId) {
            if (appId.isBlank() || appPrivateKeyPem.isBlank()) {
                return false;
            }
            try {
                String appJwt = buildShortLivedAppJwt(appId, parsePkcs8PrivateKey(appPrivateKeyPem));
                Map<?, ?> body = restClient.get()
                        .uri("/app/installations/{id}", installationId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + appJwt)
                        .retrieve()
                        .body(Map.class);
                return body != null
                        && body.get("permissions") instanceof Map<?, ?> perms
                        && "write".equalsIgnoreCase(String.valueOf(perms.get("checks")));
            } catch (RuntimeException ex) {
                return false;
            }
        }

        @Override
        public void createCompletedCheckRun(
                String installationToken,
                String repoFullName,
                String headSha,
                String conclusion,
                String title,
                String summaryMarkdown
        ) {
            if (headSha == null || !SAFE_REF_SHA_PATTERN.matcher(headSha).matches()) {
                throw new IllegalArgumentException("headSha inválido para Check Run");
            }
            if (!Set.of("success", "failure", "neutral").contains(conclusion)) {
                throw new IllegalArgumentException("Conclusión de Check Run no permitida");
            }
            String safeSummary = summaryMarkdown == null ? "" : summaryMarkdown;
            if (safeSummary.length() > 60_000) {
                safeSummary = safeSummary.substring(0, 59_990) + "...";
            }
            String name = "OMEGA · Revisión de dependencias";
            String path = repositoryPath(repoFullName);
            Map<?, ?> existing = restClient.get()
                    .uri(path + "/commits/{sha}/check-runs?check_name={name}&app_id={appId}",
                            headSha, name, appId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
                    .retrieve()
                    .body(Map.class);
            Map<String, Object> output = Map.of(
                    "title", title == null ? "OMEGA" : title.substring(0, Math.min(title.length(), 200)),
                    "summary", safeSummary);
            if (existing != null && existing.get("check_runs") instanceof List<?> runs
                    && !runs.isEmpty() && runs.getFirst() instanceof Map<?, ?> run
                    && run.get("id") instanceof Number id) {
                restClient.patch().uri(path + "/check-runs/{id}", id.longValue())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("status", "completed", "conclusion", conclusion, "output", output))
                        .retrieve().toBodilessEntity();
            } else {
                restClient.post().uri(path + "/check-runs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("name", name, "head_sha", headSha, "status", "completed",
                                "conclusion", conclusion, "output", output))
                        .retrieve().toBodilessEntity();
            }
        }

        private static String repositoryPath(String repoFullName) {
            if (repoFullName == null || !repoFullName.matches("[A-Za-z0-9_-]+/[A-Za-z0-9_.-]+")
                    || repoFullName.endsWith("/.") || repoFullName.endsWith("/..")) {
                throw new IllegalArgumentException("Repositorio inválido; se requiere propietario/repositorio");
            }
            // Keep the owner/repository separator out of URI variables, which encode it as %2F.
            return "/repos/" + repoFullName;
        }

        public static void validateAllowedTarballUri(URI uri) {
            if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())) {
                throw new SecurityException("Solo se permite HTTPS para descargar tarballs de GitHub");
            }
            if (uri.getUserInfo() != null) {
                throw new SecurityException("La URI de descarga de tarball no puede incluir credenciales userInfo");
            }
            int port = uri.getPort();
            if (port != -1 && port != 443) {
                throw new SecurityException("Puerto no permitido para descarga de tarball de GitHub: " + port);
            }
            String host = uri.getHost() != null ? uri.getHost().toLowerCase() : "";
            if (!ALLOWED_TARBALL_HOSTS.contains(host)) {
                throw new SecurityException("Host de descarga no permitido en lista blanca: " + host);
            }
        }

        private static String buildShortLivedAppJwt(String appId, PrivateKey privateKey) {
            Instant now = Instant.now();
            return Jwts.builder()
                    .issuer(appId)
                    .issuedAt(Date.from(now.minusSeconds(30)))
                    .expiration(Date.from(now.plusSeconds(300)))
                    .signWith(privateKey, Jwts.SIG.RS256)
                    .compact();
        }

        private static PrivateKey parsePkcs8PrivateKey(String pem) {
            try {
                String clean = pem
                        .replace("-----BEGIN PRIVATE KEY-----", "")
                        .replace("-----END PRIVATE KEY-----", "")
                        .replaceAll("\\s+", "");
                byte[] decoded = Base64.getDecoder().decode(clean);
                return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(decoded));
            } catch (Exception ex) {
                throw new IllegalStateException("Clave privada de GitHub App inválida (se requiere PKCS#8 PEM)", ex);
            }
        }
    }
}
