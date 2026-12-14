package com.omega.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omega.platform.domain.AuditLogEntity;
import com.omega.platform.domain.DocumentEntity;
import com.omega.platform.domain.ExpedienteEntity;
import com.omega.platform.domain.ExpedientePermissionEntity;
import com.omega.platform.domain.ExpedientePermissionLevel;
import com.omega.platform.domain.TenantEntity;
import com.omega.platform.domain.UserEntity;
import com.omega.platform.repository.AuditLogRepository;
import com.omega.platform.repository.DocumentRepository;
import com.omega.platform.repository.ExpedientePermissionRepository;
import com.omega.platform.repository.TenantRepository;
import com.omega.platform.repository.UserRepository;
import com.omega.platform.security.ExpedienteAuthorizationService;
import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.security.Role;
import com.omega.platform.security.WorkspaceMfaPolicyService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Servicio de solo lectura para el Panel de Seguridad del Expediente (L1).
 * Expone únicamente metadatos de postura y aislamiento: nunca texto documental,
 * nombres de partes ni correos electrónicos.
 */
@Service
public class LegalExpedienteSecurityService {

    public static final String HONEST_NOTICE =
            "Resumen basado en la configuración y registros actuales del despacho; "
                    + "sin señales detectadas con las reglas actuales no garantiza ausencia de amenazas desconocidas "
                    + "ni sustituye valoración probatoria jurisdiccional.";

    private final ExpedienteAuthorizationService authorization;
    private final ExpedientePermissionRepository permissionRepository;
    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;
    private final DocumentRepository documentRepository;
    private final AuditLogRepository auditLogRepository;
    private final LegalDocumentAiService legalDocumentAiService;
    private final ObjectMapper objectMapper;

    public LegalExpedienteSecurityService(
            ExpedienteAuthorizationService authorization,
            ExpedientePermissionRepository permissionRepository,
            UserRepository userRepository,
            TenantRepository tenantRepository,
            DocumentRepository documentRepository,
            AuditLogRepository auditLogRepository,
            LegalDocumentAiService legalDocumentAiService,
            ObjectMapper objectMapper
    ) {
        this.authorization = authorization;
        this.permissionRepository = permissionRepository;
        this.userRepository = userRepository;
        this.tenantRepository = tenantRepository;
        this.documentRepository = documentRepository;
        this.auditLogRepository = auditLogRepository;
        this.legalDocumentAiService = legalDocumentAiService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public SecuritySummaryResponse getSecuritySummary(OmegaPrincipal actor, UUID expedienteId) {
        ExpedienteEntity expediente = authorization.requireReadAccess(actor, expedienteId);
        UUID tenantId = actor.tenantId();

        TenantEntity tenant = tenantRepository.findByIdAndActiveTrue(tenantId).orElse(null);
        boolean orgLegal = tenant != null && WorkspaceMfaPolicyService.isOrganizationalLegalWorkspace(tenant);

        List<ExpedientePermissionEntity> grants =
                permissionRepository.findAllByTenantIdAndExpedienteIdOrderByGrantedAtAsc(tenantId, expedienteId);
        List<UserEntity> tenantUsers = userRepository.findAllByTenantIdOrderByCreatedAtAsc(tenantId);

        Map<UUID, UserEntity> usersById = new LinkedHashMap<>();
        Set<UUID> adminIds = new LinkedHashSet<>();
        for (UserEntity u : tenantUsers) {
            if (!u.isActive()) {
                continue;
            }
            usersById.put(u.getId(), u);
            if (u.getRole() == Role.ADMIN) {
                adminIds.add(u.getId());
            }
        }

        int readGrants = 0;
        int writeGrants = 0;
        Set<UUID> authorizedUserIds = new LinkedHashSet<>(adminIds);
        if (expediente.getOwnerUserId() != null) {
            authorizedUserIds.add(expediente.getOwnerUserId());
        }
        for (ExpedientePermissionEntity grant : grants) {
            if (grant.getPermission() == ExpedientePermissionLevel.WRITE) {
                writeGrants++;
            } else {
                readGrants++;
            }
            if (grant.getUserId() != null) {
                authorizedUserIds.add(grant.getUserId());
            }
        }

        int mfaEnabledCount = 0;
        int resolvedUsers = 0;
        for (UUID uid : authorizedUserIds) {
            UserEntity member = usersById.get(uid);
            if (member == null) {
                continue;
            }
            resolvedUsers++;
            if (member.isMfaEnabled()) {
                mfaEnabledCount++;
            }
        }
        int mfaTotal = resolvedUsers > 0 ? resolvedUsers : authorizedUserIds.size();
        int mfaPct = mfaTotal == 0 ? 0 : (int) Math.round((mfaEnabledCount * 100.0) / mfaTotal);

        List<DocumentEntity> caseDocs =
                documentRepository.findAllByTenantIdAndExpedienteIdOrderByCreatedAtDesc(tenantId, expedienteId);
        AiPrivacySummary aiSummary = buildAiSummary(actor, caseDocs.size());

        List<AuditLogEntity> caseLogs = auditLogRepository
                .findCaseActivity(tenantId, expedienteId.toString(), PageRequest.of(0, 50))
                .getContent();
        DossierIntegritySummary lastDossier = extractLastDossier(caseLogs);

        boolean isAdmin = actor.role() == Role.ADMIN;
        List<AuditEventSummary> recentEvents = new ArrayList<>();
        if (isAdmin) {
            for (AuditLogEntity entry : caseLogs) {
                if (recentEvents.size() >= 10) {
                    break;
                }
                recentEvents.add(new AuditEventSummary(
                        entry.getId(),
                        entry.getAction(),
                        entry.getResourceType(),
                        entry.getCreatedAt(),
                        entry.getCurrentHash()
                ));
            }
        }

        return new SecuritySummaryResponse(
                new IsolationSummary(
                        tenantId,
                        expediente.getId(),
                        expediente.getClassification().name(),
                        expediente.getStatus().name(),
                        "DESPACHO_Y_EXPEDIENTE",
                        true
                ),
                new AccessSummary(
                        authorizedUserIds.size(),
                        adminIds.size(),
                        readGrants,
                        writeGrants
                ),
                new MfaCoverageSummary(
                        mfaEnabledCount,
                        mfaTotal,
                        mfaPct,
                        orgLegal
                ),
                aiSummary,
                lastDossier,
                isAdmin,
                !isAdmin,
                List.copyOf(recentEvents),
                HONEST_NOTICE
        );
    }

    private AiPrivacySummary buildAiSummary(OmegaPrincipal actor, int totalDocuments) {
        if (legalDocumentAiService == null) {
            return new AiPrivacySummary("UNCONFIGURED", "LOCAL_TEXT", List.of(), false, totalDocuments, totalDocuments);
        }
        try {
            LegalDocumentAiService.Policy policy = legalDocumentAiService.policy(actor);
            LegalDocumentAiService.Disclosure disclosure = policy.disclosure();
            String indexingProvider = disclosure != null && disclosure.indexing() != null
                    ? disclosure.indexing().provider()
                    : "LOCAL_TEXT";
            boolean indexingLocal = disclosure == null
                    || disclosure.indexing() == null
                    || "LOCAL".equalsIgnoreCase(disclosure.indexing().destination());

            List<String> responseProviders = new ArrayList<>();
            boolean allResponsesLocal = true;
            if (disclosure != null && disclosure.responses() != null) {
                for (LegalDocumentAiService.Target target : disclosure.responses()) {
                    if (target == null) continue;
                    if (target.provider() != null && !responseProviders.contains(target.provider())) {
                        responseProviders.add(target.provider());
                    }
                    if (!"LOCAL".equalsIgnoreCase(target.destination())) {
                        allResponsesLocal = false;
                    }
                }
            }
            String mode = (indexingLocal && allResponsesLocal) ? "LOCAL" : "EXTERNAL";
            boolean accepted = policy.accepted();
            int withoutConsent = accepted ? 0 : totalDocuments;
            return new AiPrivacySummary(
                    mode,
                    indexingProvider,
                    List.copyOf(responseProviders),
                    accepted,
                    totalDocuments,
                    withoutConsent
            );
        } catch (RuntimeException ex) {
            return new AiPrivacySummary("UNCONFIGURED", "LOCAL_TEXT", List.of(), false, totalDocuments, totalDocuments);
        }
    }

    private DossierIntegritySummary extractLastDossier(List<AuditLogEntity> logs) {
        for (AuditLogEntity entry : logs) {
            if (!"EXPORT_FORENSIC_DOSSIER".equals(entry.getAction())) {
                continue;
            }
            String format = "PDF";
            String sha256 = entry.getCurrentHash();
            try {
                if (entry.getMetadataJson() != null && !entry.getMetadataJson().isBlank()) {
                    JsonNode node = objectMapper.readTree(entry.getMetadataJson());
                    if (node.hasNonNull("format") && !node.get("format").asText().isBlank()) {
                        format = node.get("format").asText();
                    }
                    if (node.hasNonNull("packageSha256") && !node.get("packageSha256").asText().isBlank()) {
                        sha256 = node.get("packageSha256").asText();
                    }
                }
            } catch (Exception ignored) {
                // Fallback seguro al hash encadenado del evento de auditoría
            }
            return new DossierIntegritySummary(true, format, sha256, entry.getCreatedAt());
        }
        return new DossierIntegritySummary(false, null, null, null);
    }

    public record IsolationSummary(
            UUID tenantId,
            UUID expedienteId,
            String classification,
            String status,
            String scope,
            boolean zeroRetentionOriginals
    ) {}

    public record AccessSummary(
            int totalAuthorizedUsers,
            int adminUsers,
            int readGrants,
            int writeGrants
    ) {}

    public record MfaCoverageSummary(
            int enabledCount,
            int totalUsers,
            int coveragePercent,
            boolean enforcedForWorkspace
    ) {}

    public record AiPrivacySummary(
            String mode,
            String indexingProvider,
            List<String> responseProviders,
            boolean policyAccepted,
            int totalDocuments,
            int documentsWithoutAiConsent
    ) {}

    public record DossierIntegritySummary(
            boolean exported,
            String format,
            String sha256Hash,
            Instant exportedAt
    ) {}

    public record AuditEventSummary(
            UUID id,
            String action,
            String resourceType,
            Instant createdAt,
            String entryHash
    ) {}

    public record SecuritySummaryResponse(
            IsolationSummary isolation,
            AccessSummary access,
            MfaCoverageSummary mfa,
            AiPrivacySummary aiPrivacy,
            DossierIntegritySummary lastDossierExport,
            boolean auditEventsVisible,
            boolean auditEventsRestrictedToAdmin,
            List<AuditEventSummary> recentAuditEvents,
            String honestNotice
    ) {}
}
