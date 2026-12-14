package com.omega.platform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.omega.platform.domain.ClassificationLevel;
import com.omega.platform.domain.ExpedienteEntity;
import com.omega.platform.security.ExpedienteAuthorizationService;
import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.security.Role;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

class LegalFactEvidenceMatrixTest {

    @Test
    void clientRoleIsBlockedFromWritingFactsAndEvidence() {
        UUID tenantId = UUID.randomUUID();
        UUID caseId = UUID.randomUUID();
        var auth = mock(ExpedienteAuthorizationService.class);
        var service = new LegalFactEvidenceMatrixService(auth, mock(JdbcTemplate.class), mock(AuditLogService.class));
        var client = new OmegaPrincipal(UUID.randomUUID(), tenantId, "cliente@firma.test", Role.CLIENT, true);

        assertThatThrownBy(() -> service.createFact(client, caseId,
                new LegalFactEvidenceMatrixService.FactMutationRequest(1, "Hecho uno", null, false, "DRAFT", null)))
                .isInstanceOf(AccessDeniedException.class);

        assertThatThrownBy(() -> service.createEvidence(client, caseId,
                new LegalFactEvidenceMatrixService.EvidenceMutationRequest(null, "Chat", "MENSAJE_DIGITAL", null, null)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void optimisticLockConflictThrows409AndAuthenticityAlertsAreAdvisory() {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID caseId = UUID.randomUUID();
        UUID factId = UUID.randomUUID();

        var auth = mock(ExpedienteAuthorizationService.class);
        when(auth.requireWriteAccess(any(), any()))
                .thenReturn(new ExpedienteEntity(tenantId, userId, "Caso", ClassificationLevel.CONFIDENTIAL));
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);

        var service = new LegalFactEvidenceMatrixService(auth, jdbc, mock(AuditLogService.class));
        var analyst = new OmegaPrincipal(userId, tenantId, "abogado@firma.test", Role.ANALYST, true);

        assertThatThrownBy(() -> service.updateFact(analyst, caseId, factId,
                new LegalFactEvidenceMatrixService.FactMutationRequest(1, "Hecho editado", null, false, "VERIFIED", 0L)))
                .isInstanceOf(ConflictException.class);

        assertThatThrownBy(() -> service.createFact(analyst, caseId,
                new LegalFactEvidenceMatrixService.FactMutationRequest(1, "Hecho\u0007hostil", null, false, "DRAFT", null)))
                .isInstanceOf(ResponseStatusException.class);

        String alert = LegalFactEvidenceMatrixService.authenticityAlertFor("MENSAJE_DIGITAL", false);
        assertThat(alert).contains("Alerta orientativa").contains("EML/MSG");
        assertThat(alert.toLowerCase()).doesNotContain("valor probatorio garantizado");
    }
}
