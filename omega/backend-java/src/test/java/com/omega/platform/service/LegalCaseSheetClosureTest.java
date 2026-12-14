package com.omega.platform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.omega.platform.domain.ClassificationLevel;
import com.omega.platform.domain.ExpedienteEntity;
import com.omega.platform.domain.ExpedienteStatus;
import com.omega.platform.repository.AuditLogRepository;
import com.omega.platform.repository.DocumentChunkRepository;
import com.omega.platform.repository.DocumentRepository;
import com.omega.platform.repository.ExpedientePermissionRepository;
import com.omega.platform.repository.ExpedienteRepository;
import com.omega.platform.security.ExpedienteAuthorizationService;
import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.security.Role;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

class LegalCaseSheetClosureTest {

    @Test
    void rejectsControlCharsInCaseSheetFieldsPerOwaspAsvs() {
        ExpedienteEntity target = new ExpedienteEntity(UUID.randomUUID(), UUID.randomUUID(), "Caso", ClassificationLevel.CONFIDENTIAL);
        assertThatThrownBy(() -> LegalCaseService.applyCaseSheet(target, "Cliente\u0007Inyectado", null, null, "CIVIL", null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("caracteres de control");
        assertThatThrownBy(() -> LegalCaseService.applyCaseSheet(target, "Cliente", null, "Juzgado\u00001", "CIVIL", null))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(LegalCaseService.SUGGESTED_STAGES).containsKeys("CIVIL", "LABORAL", "PENAL", "COMERCIAL");
    }

    @Test
    @SuppressWarnings("unchecked")
    void updateAuditRecordsOnlyChangedFieldNamesAndNeverCleartextValues() {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID caseId = UUID.randomUUID();
        ExpedienteEntity entity = new ExpedienteEntity(tenantId, userId, "Caso inicial", ClassificationLevel.CONFIDENTIAL);
        ReflectionTestUtils.setField(entity, "id", caseId);
        entity.setClientName("Cliente A");
        entity.setCaseStage("Demanda");

        ExpedienteRepository caseRepo = mock(ExpedienteRepository.class);
        AuditLogService audit = mock(AuditLogService.class);
        ExpedientePermissionRepository permRepo = mock(ExpedientePermissionRepository.class);
        when(caseRepo.findByIdAndTenantId(caseId, tenantId)).thenReturn(Optional.of(entity));
        when(caseRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(caseRepo.searchAccessibleWithSheetFilters(any(), any(), eq(true), any(), any(), any(), eq("CIVIL"), eq("Pruebas"), eq("Juzgado"), eq("%acme%"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(entity)));

        ExpedienteAuthorizationService auth = new ExpedienteAuthorizationService(caseRepo, permRepo);
        LegalCaseService service = new LegalCaseService(
                caseRepo, mock(DocumentRepository.class), mock(DocumentChunkRepository.class),
                permRepo, mock(AuditLogRepository.class), audit, auth, null);

        OmegaPrincipal actor = new OmegaPrincipal(userId, tenantId, "admin@firma.test", Role.ADMIN, true);
        var req = new LegalCaseService.UpdateCase(
                "Caso inicial", ClassificationLevel.CONFIDENTIAL, "", "", ExpedienteStatus.OPEN,
                "Cliente Secreto Renombrado", null, "Juzgado 5 Civil", "CIVIL", "Pruebas");
        service.update(actor, caseId, req);

        ArgumentCaptor<Map<String, Object>> metaCaptor = ArgumentCaptor.forClass(Map.class);
        verify(audit).record(eq(tenantId), eq(userId), eq("EXPEDIENTE_UPDATED"), eq("EXPEDIENTE"), eq(caseId.toString()), metaCaptor.capture());
        String serialized = metaCaptor.getValue().toString();
        assertThat(serialized)
                .contains("clientName", "courtName", "processType", "caseStage")
                .doesNotContain("Cliente Secreto Renombrado")
                .doesNotContain("Juzgado 5 Civil");

        var filtered = service.list(actor, 0, 20, "", null, null, "updated", "CIVIL", "Pruebas", "Juzgado", "Ácmé");
        assertThat(filtered.totalElements()).isEqualTo(1);
    }
}
