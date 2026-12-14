package com.omega.platform.web;

import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.service.LegalExpedienteSecurityService;
import com.omega.platform.service.LegalExpedienteSecurityService.SecuritySummaryResponse;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Panel de Seguridad del Expediente (L1 · solo lectura).
 * Protegido automáticamente por {@code LegalProfileAccessConfiguration} ({@code /api/v1/legal/**})
 * y {@code ExpedienteAuthorizationService}.
 */
@RestController
@RequestMapping("/api/v1/legal/expedientes")
public class LegalExpedienteSecurityController {

    private final LegalExpedienteSecurityService securityService;

    public LegalExpedienteSecurityController(LegalExpedienteSecurityService securityService) {
        this.securityService = securityService;
    }

    @GetMapping("/{id}/security-summary")
    public SecuritySummaryResponse securitySummary(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID id
    ) {
        return securityService.getSecuritySummary(actor, id);
    }
}
