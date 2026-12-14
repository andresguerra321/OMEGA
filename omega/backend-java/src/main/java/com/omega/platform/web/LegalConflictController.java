package com.omega.platform.web;

import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.service.LegalConflictService;
import com.omega.platform.service.LegalConflictService.ConflictCertificateView;
import com.omega.platform.service.LegalConflictService.ConflictCheckResponse;
import com.omega.platform.service.LegalConflictService.EthicalWallSettingView;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/legal")
public class LegalConflictController {

    private final LegalConflictService conflictService;

    public LegalConflictController(LegalConflictService conflictService) {
        this.conflictService = conflictService;
    }

    public record EthicalWallUpdateRequest(boolean ethicalWallHideRestricted) {}

    public record ConflictCheckRequest(String name, UUID excludeCaseId) {}

    @PostMapping("/conflicts")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public ConflictCheckResponse checkConflicts(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @RequestBody(required = false) ConflictCheckRequest request
    ) {
        String name = request != null ? request.name() : null;
        UUID excludeCaseId = request != null ? request.excludeCaseId() : null;
        return conflictService.checkConflicts(actor, name, excludeCaseId);
    }

    @GetMapping("/conflicts/settings")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public EthicalWallSettingView getSettings(@AuthenticationPrincipal OmegaPrincipal actor) {
        return new EthicalWallSettingView(conflictService.isEthicalWallHideRestricted(actor.tenantId()));
    }

    @PutMapping("/conflicts/settings")
    @PreAuthorize("hasRole('ADMIN')")
    public EthicalWallSettingView updateSettings(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @RequestBody EthicalWallUpdateRequest request
    ) {
        return conflictService.updateEthicalWallSetting(actor, request != null && request.ethicalWallHideRestricted());
    }

    @GetMapping("/conflicts/certificates")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public List<ConflictCertificateView> listCertificates(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @RequestParam(name = "expedienteId", required = false) UUID expedienteId
    ) {
        return conflictService.listCertificates(actor.tenantId(), expedienteId);
    }

    @GetMapping("/conflicts/certificates/{certificateId}/download")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public ResponseEntity<ConflictCertificateView> downloadCertificate(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID certificateId
    ) {
        ConflictCertificateView cert = conflictService.getCertificate(actor, certificateId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("constancia-conflicto-" + cert.id() + ".json")
                .build());
        return ResponseEntity.ok().headers(headers).body(cert);
    }
}
