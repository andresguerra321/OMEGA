package com.omega.platform.web;

import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.service.LegalFactEvidenceMatrixService;
import com.omega.platform.service.LegalFactEvidenceMatrixService.EvidenceItem;
import com.omega.platform.service.LegalFactEvidenceMatrixService.EvidenceMutationRequest;
import com.omega.platform.service.LegalFactEvidenceMatrixService.FactItem;
import com.omega.platform.service.LegalFactEvidenceMatrixService.FactMutationRequest;
import com.omega.platform.service.LegalFactEvidenceMatrixService.LinkMutationRequest;
import com.omega.platform.service.LegalFactEvidenceMatrixService.MatrixResponse;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Matriz Hechos-Pruebas (L5 · F3).
 * Protegido por {@code LegalProfileAccessConfiguration} ({@code /api/v1/legal/**})
 * y bloqueo de escritura para rol {@code CLIENT}.
 */
@RestController
@RequestMapping("/api/v1/legal/expedientes/{expedienteId}/matrix")
public class LegalFactEvidenceMatrixController {

    private final LegalFactEvidenceMatrixService matrixService;

    public LegalFactEvidenceMatrixController(LegalFactEvidenceMatrixService matrixService) {
        this.matrixService = matrixService;
    }

    @GetMapping
    public MatrixResponse getMatrix(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID expedienteId
    ) {
        return matrixService.getMatrix(actor, expedienteId);
    }

    @PostMapping("/facts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public FactItem createFact(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID expedienteId,
            @RequestBody FactMutationRequest request
    ) {
        return matrixService.createFact(actor, expedienteId, request);
    }

    @PutMapping("/facts/{factId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public FactItem updateFact(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID expedienteId,
            @PathVariable UUID factId,
            @RequestBody FactMutationRequest request
    ) {
        return matrixService.updateFact(actor, expedienteId, factId, request);
    }

    @DeleteMapping("/facts/{factId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public void deleteFact(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID expedienteId,
            @PathVariable UUID factId
    ) {
        matrixService.deleteFact(actor, expedienteId, factId);
    }

    @PostMapping("/evidence")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public EvidenceItem createEvidence(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID expedienteId,
            @RequestBody EvidenceMutationRequest request
    ) {
        return matrixService.createEvidence(actor, expedienteId, request);
    }

    @PostMapping("/links")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public void link(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID expedienteId,
            @RequestBody LinkMutationRequest request
    ) {
        matrixService.linkFactEvidence(actor, expedienteId, request.factId(), request.evidenceId(), request.relationNote());
    }

    @DeleteMapping("/links/{factId}/{evidenceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public void unlink(
            @AuthenticationPrincipal OmegaPrincipal actor,
            @PathVariable UUID expedienteId,
            @PathVariable UUID factId,
            @PathVariable UUID evidenceId
    ) {
        matrixService.unlinkFactEvidence(actor, expedienteId, factId, evidenceId);
    }
}
