package com.omega.platform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.security.Role;
import com.omega.platform.security.TenantContext;
import com.omega.platform.security.TenantScope;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

class LegalConflictsV2AndDossierV3Test {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void ethicalWallHidesRestrictedMatchesAndIssuesZeroCleartextCertificate() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        TenantContext.set(new TenantScope(tenantId, userId, Role.ANALYST, null));

        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        when(jdbc.queryForList(anyString(), eq(Boolean.class), eq(tenantId))).thenReturn(List.of(Boolean.TRUE));
        doAnswer(inv -> {
            RowCallbackHandler rch = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getBoolean("accessible")).thenReturn(false);
            rch.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));

        LegalConflictService service = new LegalConflictService(jdbc, audit, null);
        OmegaPrincipal actor = new OmegaPrincipal(userId, tenantId, "abogado@firma.test", Role.ANALYST, true);

        var response = service.checkConflicts(actor, "Sociedad Secreta S.A.", null);
        assertThat(response.ethicalWallApplied()).isTrue();
        assertThat(response.restrictedMatches()).isZero();
        assertThat(response.totalMatches()).isZero();
        assertThat(response.certificateId()).isNotNull();
        assertThat(response.certificateSha256()).hasSize(64);

        ArgumentCaptor<Map<String, Object>> metaCaptor = ArgumentCaptor.forClass(Map.class);
        verify(audit).record(eq(tenantId), eq(userId), eq("LEGAL_CONFLICT_CHECK"), eq("TENANT"),
                eq(tenantId.toString()), metaCaptor.capture());
        assertThat(metaCaptor.getValue().toString()).doesNotContain("Sociedad Secreta");
    }
}
