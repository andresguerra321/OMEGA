package com.omega.platform.web;

import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.service.LegalDeskSecurityService;
import com.omega.platform.service.LegalDeskSecurityService.DeskFileInspectionResult;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Seguridad del Despacho (L2 · Q12).
 * Protegido automáticamente por {@code LegalProfileAccessConfiguration} ({@code /api/v1/legal/**}).
 */
@RestController
@RequestMapping("/api/v1/legal/desk-security")
public class LegalDeskSecurityController {

    private final LegalDeskSecurityService deskSecurityService;

    public LegalDeskSecurityController(LegalDeskSecurityService deskSecurityService) {
        this.deskSecurityService = deskSecurityService;
    }

    @PostMapping(value = "/inspect-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public DeskFileInspectionResult inspectFile(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @RequestPart("file") MultipartFile file
    ) {
        return deskSecurityService.inspectFile(actor, file);
    }
}
