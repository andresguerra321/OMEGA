package com.omega.platform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omega.platform.domain.AuditLogEntity;
import com.omega.platform.domain.ClassificationLevel;
import com.omega.platform.domain.DocumentEntity;
import com.omega.platform.domain.DocumentStatus;
import com.omega.platform.domain.ExpedienteEntity;
import com.omega.platform.domain.ExpedientePermissionEntity;
import com.omega.platform.domain.ExpedientePermissionLevel;
import com.omega.platform.domain.TenantEntity;
import com.omega.platform.domain.TenantProfile;
import com.omega.platform.domain.UserEntity;
import com.omega.platform.repository.AuditLogRepository;
import com.omega.platform.repository.DocumentRepository;
import com.omega.platform.repository.ExpedientePermissionRepository;
import com.omega.platform.repository.ExpedienteRepository;
import com.omega.platform.repository.TenantRepository;
import com.omega.platform.repository.UserRepository;
import com.omega.platform.security.ExpedienteAuthorizationService;
import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.security.Role;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

class LegalExpedienteSecurityTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void adminReceivesFullPostureMfaAiDossierHashAndAuditEventsWithoutAnyPiiOrDocumentText() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID analystId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        UUID caseId = UUID.randomUUID();

        ExpedienteEntity expediente = new ExpedienteEntity(tenantId, adminId, "Demanda confidencial", ClassificationLevel.CONFIDENTIAL);
        ReflectionTestUtils.setField(expediente, "id", caseId);
        expediente.setClientName("ACME Cliente Privado S.A.");
        expediente.setCounterpartyName("Contraparte Reservada Ltda.");

        TenantEntity tenant = new TenantEntity("firma-legal", "Firma Legal", TenantProfile.LEGAL);
        ReflectionTestUtils.setField(tenant, "id", tenantId);
        tenant.setAccountType("ORGANIZATION");
        tenant.setOrganizationId(UUID.randomUUID());

        UserEntity admin = new UserEntity(tenantId, "admin@firma.test", "hash", "Admin Uno", Role.ADMIN);
        ReflectionTestUtils.setField(admin, "id", adminId);
        admin.setMfaEnabled(true);

        UserEntity analyst = new UserEntity(tenantId, "abogado@firma.test", "hash", "Abogado Dos", Role.ANALYST);
        ReflectionTestUtils.setField(analyst, "id", analystId);
        analyst.setMfaEnabled(true);

        UserEntity client = new UserEntity(tenantId, "cliente@firma.test", "hash", "Cliente Tres", Role.CLIENT);
        ReflectionTestUtils.setField(client, "id", clientId);
        client.setMfaEnabled(false);

        ExpedientePermissionEntity pWrite = new ExpedientePermissionEntity(tenantId, caseId, analystId, ExpedientePermissionLevel.WRITE);
        ExpedientePermissionEntity pRead = new ExpedientePermissionEntity(tenantId, caseId, clientId, ExpedientePermissionLevel.READ);

        DocumentEntity doc = new DocumentEntity(
                tenantId, caseId, adminId, "contrato_secreto.pdf", "a".repeat(64), 12, "text-embedding-3-small", false, DocumentStatus.INDEXED);

        String dossierSha = "9f4a82c17e0b4d19a61c38f85b2e91d49f4a82c17e0b4d19a61c38f85b2e91d4";
        AuditLogEntity exportLog = new AuditLogEntity(
                tenantId, adminId, "EXPORT_FORENSIC_DOSSIER", "EXPEDIENTE", caseId.toString(),
                "{\"format\":\"PDF\",\"documentCount\":1}", "0".repeat(64), dossierSha, Instant.parse("2026-12-13T18:00:00Z"));
        ReflectionTestUtils.setField(exportLog, "id", UUID.randomUUID());

        ExpedienteRepository expRepo = mock(ExpedienteRepository.class);
        ExpedientePermissionRepository permRepo = mock(ExpedientePermissionRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        TenantRepository tenantRepo = mock(TenantRepository.class);
        DocumentRepository docRepo = mock(DocumentRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        LegalDocumentAiService aiService = mock(LegalDocumentAiService.class);

        when(expRepo.findByIdAndTenantId(caseId, tenantId)).thenReturn(Optional.of(expediente));
        when(permRepo.findAllByTenantIdAndExpedienteIdOrderByGrantedAtAsc(tenantId, caseId)).thenReturn(List.of(pWrite, pRead));
        when(permRepo.findByTenantIdAndExpedienteIdAndUserId(tenantId, caseId, analystId)).thenReturn(Optional.of(pWrite));
        when(permRepo.findByTenantIdAndExpedienteIdAndUserId(tenantId, caseId, clientId)).thenReturn(Optional.of(pRead));
        when(userRepo.findAllByTenantIdOrderByCreatedAtAsc(tenantId)).thenReturn(List.of(admin, analyst, client));
        when(tenantRepo.findByIdAndActiveTrue(tenantId)).thenReturn(Optional.of(tenant));
        when(docRepo.findAllByTenantIdAndExpedienteIdOrderByCreatedAtDesc(tenantId, caseId)).thenReturn(List.of(doc));
        when(auditRepo.findCaseActivity(eq(tenantId), eq(caseId.toString()), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(exportLog)));
        when(aiService.policy(any())).thenReturn(new LegalDocumentAiService.Policy(
                "fp-1",
                new LegalDocumentAiService.Disclosure(
                        new LegalDocumentAiService.Target("OLLAMA", "nomic-embed-text", "LOCAL"),
                        List.of(new LegalDocumentAiService.Target("OLLAMA", "llama3.2", "LOCAL"))),
                false,
                true));

        ExpedienteAuthorizationService auth = new ExpedienteAuthorizationService(expRepo, permRepo);
        LegalExpedienteSecurityService service = new LegalExpedienteSecurityService(
                auth, permRepo, userRepo, tenantRepo, docRepo, auditRepo, aiService, mapper);

        OmegaPrincipal adminActor = new OmegaPrincipal(adminId, tenantId, "admin@firma.test", Role.ADMIN, true);
        var summary = service.getSecuritySummary(adminActor, caseId);

        assertThat(summary.isolation().classification()).isEqualTo("CONFIDENTIAL");
        assertThat(summary.access().totalAuthorizedUsers()).isEqualTo(3);
        assertThat(summary.access().adminUsers()).isEqualTo(1);
        assertThat(summary.access().writeGrants()).isEqualTo(1);
        assertThat(summary.access().readGrants()).isEqualTo(1);
        assertThat(summary.mfa().enabledCount()).isEqualTo(2);
        assertThat(summary.mfa().totalUsers()).isEqualTo(3);
        assertThat(summary.mfa().coveragePercent()).isEqualTo(67);
        assertThat(summary.mfa().enforcedForWorkspace()).isTrue();
        assertThat(summary.aiPrivacy().mode()).isEqualTo("LOCAL");
        assertThat(summary.aiPrivacy().policyAccepted()).isFalse();
        assertThat(summary.aiPrivacy().documentsWithoutAiConsent()).isEqualTo(1);
        assertThat(summary.lastDossierExport().exported()).isTrue();
        assertThat(summary.lastDossierExport().sha256Hash()).isEqualTo(dossierSha);
        assertThat(summary.auditEventsVisible()).isTrue();
        assertThat(summary.recentAuditEvents()).hasSize(1);
        assertThat(summary.honestNotice()).contains("sin señales detectadas con las reglas actuales");

        // Garantía estricta: cero PII, cero nombres de partes, cero nombres de archivo y cero emails
        String json = mapper.writeValueAsString(summary);
        assertThat(json)
                .doesNotContain("ACME Cliente Privado")
                .doesNotContain("Contraparte Reservada")
                .doesNotContain("contrato_secreto.pdf")
                .doesNotContain("admin@firma.test")
                .doesNotContain("abogado@firma.test")
                .doesNotContain("cliente@firma.test");

        // ANALYST y CLIENT nunca reciben eventos de auditoría del caso
        OmegaPrincipal analystActor = new OmegaPrincipal(analystId, tenantId, "abogado@firma.test", Role.ANALYST, true);
        var analystSummary = service.getSecuritySummary(analystActor, caseId);
        assertThat(analystSummary.auditEventsVisible()).isFalse();
        assertThat(analystSummary.auditEventsRestrictedToAdmin()).isTrue();
        assertThat(analystSummary.recentAuditEvents()).isEmpty();

        OmegaPrincipal clientActor = new OmegaPrincipal(clientId, tenantId, "cliente@firma.test", Role.CLIENT, true);
        var clientSummary = service.getSecuritySummary(clientActor, caseId);
        assertThat(clientSummary.auditEventsVisible()).isFalse();
        assertThat(clientSummary.recentAuditEvents()).isEmpty();

        // Aislamiento cross-tenant -> 404 (ResourceNotFoundException)
        OmegaPrincipal otherTenant = new OmegaPrincipal(UUID.randomUUID(), UUID.randomUUID(), "otro@firma.test", Role.ADMIN, true);
        assertThatThrownBy(() -> service.getSecuritySummary(otherTenant, caseId))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
