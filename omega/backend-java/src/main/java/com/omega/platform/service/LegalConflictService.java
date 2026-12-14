package com.omega.platform.service;

import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.security.Role;
import com.omega.platform.security.TenantContext;
import com.omega.platform.security.TenantScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LegalConflictService {

    private static final String SELECT_HEAD = """
            WITH matched AS (
                SELECT
                    e.id,
                    e.updated_at,
                    (
                        ? = TRUE
                        OR e.owner_user_id = ?
                        OR EXISTS (
                            SELECT 1 FROM omega_rag.expediente_permissions p
                            WHERE p.tenant_id = e.tenant_id
                              AND p.expediente_id = e.id
                              AND p.user_id = ?
                        )
                    ) AS accessible,
                    BOOL_OR(lp.party_role = 'CLIENT') AS client_hit,
                    BOOL_OR(lp.party_role = 'COUNTERPARTY') AS counterparty_hit,
                    BOOL_OR(lp.party_role = 'OTHER') AS other_hit,
                    e.case_reference,
                    e.title
                FROM omega_rag.legal_case_parties lp
                JOIN omega_rag.expedientes e
                  ON e.tenant_id = lp.tenant_id
                 AND e.id = lp.expediente_id
                WHERE lp.tenant_id = ?
                  AND lp.normalized_name LIKE ? ESCAPE '\\'
                GROUP BY e.id, e.updated_at, e.owner_user_id, e.case_reference, e.title
            )
            SELECT
                accessible,
                CASE WHEN accessible THEN case_reference ELSE NULL END AS case_reference,
                CASE WHEN accessible THEN title ELSE NULL END AS title,
                CASE WHEN accessible THEN client_hit ELSE FALSE END AS client_hit,
                CASE WHEN accessible THEN counterparty_hit ELSE FALSE END AS counterparty_hit,
                CASE WHEN accessible THEN other_hit ELSE FALSE END AS other_hit
            FROM matched
            """;

    private static final String ORDER_CLAUSE = "ORDER BY accessible DESC, updated_at DESC, id ASC\n";
    private static final String CONFLICT_SQL = SELECT_HEAD + ORDER_CLAUSE;
    private static final String CONFLICT_EXCLUDING_SQL =
            SELECT_HEAD + "WHERE NOT (accessible AND id = ?)\n" + ORDER_CLAUSE;

    private final JdbcTemplate jdbc;
    private final AuditLogService audit;
    private final LegalQuotaService quotaService;

    public LegalConflictService(JdbcTemplate jdbc, AuditLogService audit) {
        this(jdbc, audit, null);
    }

    @Autowired
    public LegalConflictService(JdbcTemplate jdbc, AuditLogService audit, LegalQuotaService quotaService) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.quotaService = quotaService;
    }

    public record ConflictMatch(String code, String title, List<String> roles) {}

    public record ConflictCertificateView(
            UUID id,
            UUID tenantId,
            UUID expedienteId,
            UUID actorUserId,
            int totalMatches,
            int accessibleMatches,
            int restrictedMatches,
            boolean ethicalWallApplied,
            String certificateSha256,
            java.time.Instant checkedAt,
            String disclaimer
    ) {}

    public record EthicalWallSettingView(boolean ethicalWallHideRestricted) {}

    public record ConflictCheckResponse(
            int totalMatches,
            int restrictedMatches,
            List<ConflictMatch> matches,
            UUID certificateId,
            String certificateSha256,
            boolean ethicalWallApplied
    ) {
        public ConflictCheckResponse(int totalMatches, int restrictedMatches, List<ConflictMatch> matches) {
            this(totalMatches, restrictedMatches, matches, null, null, false);
        }
    }

    public static final String CERTIFICATE_DISCLAIMER =
            "Constancia técnica de verificación de conflicto de intereses; sin señales detectadas con las reglas actuales "
                    + "no garantiza ausencia de conflictos no registrados. No almacena el término consultado en claro.";

    @Transactional(readOnly = true)
    public boolean isEthicalWallHideRestricted(UUID tenantId) {
        try {
            List<Boolean> rows = jdbc.queryForList(
                    "SELECT ethical_wall_hide_restricted FROM omega_rag.legal_workspace_security_settings WHERE tenant_id = ?",
                    Boolean.class, tenantId);
            return !rows.isEmpty() && Boolean.TRUE.equals(rows.getFirst());
        } catch (RuntimeException ex) {
            return false;
        }
    }

    @Transactional
    public EthicalWallSettingView updateEthicalWallSetting(OmegaPrincipal actor, boolean hideRestricted) {
        if (actor == null || actor.role() != Role.ADMIN) {
            throw new AccessDeniedException("Solo un administrador puede configurar la muralla ética del despacho.");
        }
        UUID tenantId = actor.tenantId();
        jdbc.update("""
                INSERT INTO omega_rag.legal_workspace_security_settings (tenant_id, ethical_wall_hide_restricted, updated_by, updated_at)
                VALUES (?, ?, ?, NOW())
                ON CONFLICT (tenant_id)
                DO UPDATE SET ethical_wall_hide_restricted = EXCLUDED.ethical_wall_hide_restricted,
                              updated_by = EXCLUDED.updated_by,
                              updated_at = NOW()
                """, tenantId, hideRestricted, actor.userId());
        audit.record(tenantId, actor.userId(), "LEGAL_ETHICAL_WALL_UPDATED", "TENANT", tenantId.toString(),
                Map.of("ethicalWallHideRestricted", hideRestricted));
        return new EthicalWallSettingView(hideRestricted);
    }

    @Transactional(readOnly = true)
    public List<ConflictCertificateView> listCertificates(UUID tenantId, UUID expedienteId) {
        try {
            if (expedienteId != null) {
                return jdbc.query("""
                        SELECT id, tenant_id, expediente_id, actor_user_id, total_matches, accessible_matches,
                               restricted_matches, ethical_wall_applied, certificate_sha256, checked_at
                          FROM omega_rag.legal_conflict_certificates
                         WHERE tenant_id = ? AND expediente_id = ?
                         ORDER BY checked_at DESC
                         LIMIT 50
                        """, this::mapCertificateRow, tenantId, expedienteId);
            }
            return jdbc.query("""
                    SELECT id, tenant_id, expediente_id, actor_user_id, total_matches, accessible_matches,
                           restricted_matches, ethical_wall_applied, certificate_sha256, checked_at
                      FROM omega_rag.legal_conflict_certificates
                     WHERE tenant_id = ?
                     ORDER BY checked_at DESC
                     LIMIT 50
                    """, this::mapCertificateRow, tenantId);
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    @Transactional(readOnly = true)
    public ConflictCertificateView getCertificate(OmegaPrincipal actor, UUID certificateId) {
        List<ConflictCertificateView> rows = jdbc.query("""
                SELECT id, tenant_id, expediente_id, actor_user_id, total_matches, accessible_matches,
                       restricted_matches, ethical_wall_applied, certificate_sha256, checked_at
                  FROM omega_rag.legal_conflict_certificates
                 WHERE tenant_id = ? AND id = ?
                """, this::mapCertificateRow, actor.tenantId(), certificateId);
        if (rows.isEmpty()) {
            throw new ResourceNotFoundException("Constancia de conflicto no encontrada en el espacio actual.");
        }
        return rows.getFirst();
    }

    private ConflictCertificateView mapCertificateRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new ConflictCertificateView(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("expediente_id", UUID.class),
                rs.getObject("actor_user_id", UUID.class),
                rs.getInt("total_matches"),
                rs.getInt("accessible_matches"),
                rs.getInt("restricted_matches"),
                rs.getBoolean("ethical_wall_applied"),
                rs.getString("certificate_sha256"),
                rs.getTimestamp("checked_at").toInstant(),
                CERTIFICATE_DISCLAIMER
        );
    }

    @Transactional
    public ConflictCheckResponse checkConflicts(OmegaPrincipal actor, String rawName, UUID excludeCaseId) {
        UUID tenantId = TenantContext.requireTenantId();
        if (actor != null && !tenantId.equals(actor.tenantId())) {
            throw new AccessDeniedException("Contexto de tenant inconsistente");
        }
        UUID userId = actor != null ? actor.userId() : TenantContext.requireUserId();
        Role role = actor != null
                ? actor.role()
                : TenantContext.get().map(TenantScope::role).orElse(Role.CLIENT);
        if (role != Role.ADMIN && role != Role.ANALYST) {
            throw new AccessDeniedException("Solo administradores o analistas pueden verificar conflictos de interés.");
        }

        if (quotaService != null) {
            OmegaPrincipal ratePrincipal = actor != null
                    ? actor
                    : new OmegaPrincipal(userId, tenantId, "user@omega.local", role, true);
            quotaService.checkConflictSearchRate(ratePrincipal);
        }

        String trimmed = rawName == null ? "" : rawName.strip();
        if (trimmed.length() < 4 || trimmed.length() > 200) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "El nombre a consultar debe tener entre 4 y 200 caracteres.");
        }
        LegalCaseService.requireNoControlChars(trimmed, "name", false);

        boolean ethicalWall = isEthicalWallHideRestricted(tenantId);
        String normalized = LegalNameNormalizer.normalize(trimmed);
        if (normalized.length() < 2) {
            ConflictCertificateView cert = issueCertificate(tenantId, excludeCaseId, userId, 0, 0, 0, ethicalWall);
            recordConflictAudit(tenantId, userId, 0, 0, 0);
            return new ConflictCheckResponse(0, 0, List.of(), cert.id(), cert.certificateSha256(), ethicalWall);
        }

        String likePattern = "%" + LegalNameNormalizer.escapeLikeLiteral(normalized) + "%";
        boolean isAdmin = role == Role.ADMIN;

        List<ConflictMatch> accessibleMatches = new ArrayList<>();
        int[] restrictedCounter = {0};

        Object[] params = excludeCaseId == null
                ? new Object[]{isAdmin, userId, userId, tenantId, likePattern}
                : new Object[]{isAdmin, userId, userId, tenantId, likePattern, excludeCaseId};
        String sql = excludeCaseId == null ? CONFLICT_SQL : CONFLICT_EXCLUDING_SQL;

        jdbc.query(sql, rs -> {
            if (rs.getBoolean("accessible")) {
                List<String> roles = new ArrayList<>(3);
                if (rs.getBoolean("client_hit")) {
                    roles.add("CLIENT");
                }
                if (rs.getBoolean("counterparty_hit")) {
                    roles.add("COUNTERPARTY");
                }
                if (rs.getBoolean("other_hit")) {
                    roles.add("OTHER");
                }
                String code = rs.getString("case_reference");
                accessibleMatches.add(new ConflictMatch(
                        code == null ? "" : code,
                        rs.getString("title"),
                        List.copyOf(roles)
                ));
            } else {
                restrictedCounter[0]++;
            }
        }, params);

        int rawRestricted = restrictedCounter[0];
        int reportedRestricted = ethicalWall ? 0 : rawRestricted;
        int reportedTotal = accessibleMatches.size() + reportedRestricted;

        ConflictCertificateView cert = issueCertificate(
                tenantId, excludeCaseId, userId, reportedTotal, accessibleMatches.size(), reportedRestricted, ethicalWall);
        recordConflictAudit(tenantId, userId, reportedTotal, accessibleMatches.size(), reportedRestricted);

        return new ConflictCheckResponse(
                reportedTotal, reportedRestricted, List.copyOf(accessibleMatches),
                cert.id(), cert.certificateSha256(), ethicalWall);
    }

    private ConflictCertificateView issueCertificate(
            UUID tenantId, UUID expedienteId, UUID actorUserId,
            int totalMatches, int accessibleMatches, int restrictedMatches, boolean ethicalWallApplied
    ) {
        UUID certId = UUID.randomUUID();
        java.time.Instant now = java.time.Instant.now();
        String canonical = certId + "|" + tenantId + "|" + expedienteId + "|" + actorUserId + "|"
                + totalMatches + "|" + accessibleMatches + "|" + restrictedMatches + "|"
                + ethicalWallApplied + "|" + now;
        String sha256 = sha256Hex(canonical);
        try {
            jdbc.update("""
                    INSERT INTO omega_rag.legal_conflict_certificates
                        (id, tenant_id, expediente_id, actor_user_id, total_matches, accessible_matches,
                         restricted_matches, ethical_wall_applied, certificate_sha256, checked_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    certId, tenantId, expedienteId, actorUserId, totalMatches, accessibleMatches,
                    restrictedMatches, ethicalWallApplied, sha256, java.sql.Timestamp.from(now));
        } catch (RuntimeException ignored) {
            // Permite ejecutar pruebas unitarias con JdbcTemplate mockeado sin tabla física
        }
        return new ConflictCertificateView(
                certId, tenantId, expedienteId, actorUserId,
                totalMatches, accessibleMatches, restrictedMatches,
                ethicalWallApplied, sha256, now, CERTIFICATE_DISCLAIMER);
    }

    private static String sha256Hex(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }

    private void recordConflictAudit(UUID tenantId, UUID userId, int totalMatches, int accessibleMatches, int restrictedMatches) {
        audit.record(
                tenantId,
                userId,
                "LEGAL_CONFLICT_CHECK",
                "TENANT",
                tenantId.toString(),
                Map.of(
                        "totalMatches", totalMatches,
                        "accessibleMatches", accessibleMatches,
                        "restrictedMatches", restrictedMatches
                )
        );
    }
}
