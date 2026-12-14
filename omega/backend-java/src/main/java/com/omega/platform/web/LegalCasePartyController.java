package com.omega.platform.web;

import com.omega.platform.security.ExpedienteAuthorizationService;
import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.service.AuditLogService;
import com.omega.platform.service.LegalCasePartyService;
import com.omega.platform.service.LegalCasePartyService.CasePartyView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * CRUD de partes múltiples por expediente (L4 · W2).
 * Protegido por {@code LegalProfileAccessConfiguration} ({@code /api/v1/legal/**})
 * y {@code ExpedienteAuthorizationService}.
 */
@RestController
@RequestMapping("/api/v1/legal/expedientes/{expedienteId}/parties")
public class LegalCasePartyController {

    private final ExpedienteAuthorizationService authorization;
    private final LegalCasePartyService partyService;
    private final AuditLogService audit;

    public LegalCasePartyController(
            ExpedienteAuthorizationService authorization,
            LegalCasePartyService partyService,
            AuditLogService audit
    ) {
        this.authorization = authorization;
        this.partyService = partyService;
        this.audit = audit;
    }

    public record AddPartyRequest(
            @NotBlank String partyRole,
            @NotBlank @Size(min = 1, max = 200) String displayName
    ) {}

    @GetMapping
    public List<CasePartyView> list(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID expedienteId
    ) {
        authorization.requireReadAccess(actor, expedienteId);
        return partyService.listParties(actor.tenantId(), expedienteId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CasePartyView add(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID expedienteId,
            @Valid @RequestBody AddPartyRequest request
    ) {
        authorization.requireWriteAccess(actor, expedienteId);
        CasePartyView created = partyService.addAdditionalParty(
                actor.tenantId(), expedienteId, request.partyRole(), request.displayName());
        if (audit != null) {
            audit.record(actor.tenantId(), actor.userId(), "LEGAL_CASE_PARTY_ADDED", "EXPEDIENTE",
                    expedienteId.toString(), Map.of("partyId", created.id().toString(), "partyRole", created.partyRole()));
        }
        return created;
    }

    @DeleteMapping("/{partyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID expedienteId,
            @PathVariable UUID partyId
    ) {
        authorization.requireWriteAccess(actor, expedienteId);
        partyService.deleteAdditionalParty(actor.tenantId(), expedienteId, partyId);
        if (audit != null) {
            audit.record(actor.tenantId(), actor.userId(), "LEGAL_CASE_PARTY_REMOVED", "EXPEDIENTE",
                    expedienteId.toString(), Map.of("partyId", partyId.toString()));
        }
    }
}
