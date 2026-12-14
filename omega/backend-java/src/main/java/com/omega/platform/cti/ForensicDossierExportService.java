package com.omega.platform.cti;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omega.platform.domain.AuditLogEntity;
import com.omega.platform.repository.AuditLogRepository;
import com.omega.platform.repository.DocumentRepository;
import com.omega.platform.repository.ExpedientePermissionRepository;
import com.omega.platform.security.ExpedienteAuthorizationService;
import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.security.TenantContext;
import com.omega.platform.service.AuditLogService;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.openpdf.text.Document;
import org.openpdf.text.Font;
import org.openpdf.text.FontFactory;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ForensicDossierExportService {
    private final ExpedienteAuthorizationService authorization;
    private final DocumentRepository documents;
    private final AuditLogRepository logs;
    private final AuditLogService audit;
    private final ObjectMapper mapper;
    private final ExpedientePermissionRepository permissions;

    @Autowired
    private com.omega.platform.security.WorkspaceMfaPolicyService mfaPolicy;

    @Autowired(required = false)
    private com.omega.platform.service.LegalCasePartyService partyService;

    @Autowired(required = false)
    private com.omega.platform.service.LegalConflictService conflictService;

    public ForensicDossierExportService(ExpedienteAuthorizationService authorization, DocumentRepository documents,
            AuditLogRepository logs, AuditLogService audit, ObjectMapper mapper) {
        this(authorization, documents, logs, audit, mapper, null);
    }

    @Autowired
    public ForensicDossierExportService(ExpedienteAuthorizationService authorization, DocumentRepository documents,
            AuditLogRepository logs, AuditLogService audit, ObjectMapper mapper,
            ExpedientePermissionRepository permissions) {
        this.authorization = authorization;
        this.documents = documents;
        this.logs = logs;
        this.audit = audit;
        this.mapper = mapper;
        this.permissions = permissions;
    }

    @Transactional
    public DossierExportPayload exportAsJson(UUID expedienteId) { return collect(expedienteId, "JSON"); }

    @Transactional
    public byte[] exportAsPdf(UUID expedienteId) {
        DossierExportPayload payload = collect(expedienteId, "PDF");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Document pdf = new Document(org.openpdf.text.PageSize.A4, 40, 40, 42, 42);
        PdfWriter.getInstance(pdf, output);
        pdf.addTitle("OMEGA · Informe verificable de seguridad");
        pdf.addCreator("OMEGA · Exportación local");
        try {
            pdf.open();
            pdf.add(new Paragraph("OMEGA · Informe verificable de seguridad", font(18, true)));
            pdf.add(new Paragraph(payload.caseMetadata().title() + " · " + payload.exportedAtUtc(), font(10, false)));
            section(pdf, "1. Resumen Ejecutivo para el Usuario");
            pdf.add(new Paragraph("Riesgo registrado: " + payload.riskLevel() + ". " + payload.executiveSummary(), font(11, false)));
            pdf.add(new Paragraph("Expediente: " + expedienteId + " · Clasificación: " + payload.caseMetadata().classification(), font(10, false)));
            var meta = payload.caseMetadata();
            PdfPTable sheet = table("Ficha del caso", "Valor");
            row(sheet, "Radicado / referencia", orNone(meta.caseReference()));
            row(sheet, "Estado", orNone(meta.status()));
            row(sheet, "Cliente", orNone(meta.clientName()));
            row(sheet, "Contraparte", orNone(meta.counterpartyName()));
            row(sheet, "Juzgado o autoridad", orNone(meta.courtName()));
            row(sheet, "Tipo de proceso", orNone(meta.processType()));
            row(sheet, "Etapa", orNone(meta.caseStage()));
            pdf.add(sheet);
            section(pdf, "2. Inventario de Evidencia y Hashes SHA-256");
            PdfPTable inventory = table("Documento / estado", "SHA-256 / clasificación");
            for (EvidenceItem item : payload.evidence()) {
                row(inventory, item.originalFilename() + "\n" + item.status(), item.sha256Hash() + "\n" + item.classification());
            }
            if (payload.evidence().isEmpty()) row(inventory, "Sin documentos registrados", "No se inventa evidencia");
            pdf.add(inventory);
            section(pdf, "3. Indicadores y Hallazgos Técnicos Correlacionados");
            if (payload.findings().isEmpty()) pdf.add(new Paragraph("No hay hallazgos persistidos y asociados a este expediente. Los resultados efímeros no registrados no pueden reconstruirse.", font(10, false)));
            for (FindingItem finding : payload.findings()) {
                pdf.add(new Paragraph(finding.action() + " · " + finding.createdAtUtc(), font(10, true)));
                pdf.add(new Paragraph(finding.explanation(), font(10, false)));
                pdf.add(new Paragraph(finding.technicalEvidence().toString(), font(9, false)));
            }
            section(pdf, "4. Permisos Vigentes del Expediente");
            PdfPTable permTable = table("Usuario (ID)", "Nivel / Fecha UTC");
            if (payload.activePermissions().isEmpty()) {
                row(permTable, "Sin permisos delegados adicionales", "Acceso restringido a propietario y administradores");
            } else {
                for (PermissionItem perm : payload.activePermissions()) {
                    row(permTable, String.valueOf(perm.userId()), perm.permission() + "\n" + perm.grantedAtUtc());
                }
            }
            pdf.add(permTable);
            if (!payload.caseParties().isEmpty()) {
                section(pdf, "4.1 Partes Registradas del Expediente");
                PdfPTable partyTable = table("Rol", "Nombre registrado");
                for (CasePartyItem party : payload.caseParties()) {
                    row(partyTable, party.partyRole() + (party.primary() ? " (Principal)" : ""), party.displayName());
                }
                pdf.add(partyTable);
            }
            if (!payload.conflictCertificates().isEmpty()) {
                section(pdf, "4.2 Constancias de Verificación de Conflictos");
                PdfPTable certTable = table("Fecha UTC / Coincidencias", "SHA-256 Constancia");
                for (ConflictCertificateItem cert : payload.conflictCertificates()) {
                    row(certTable, cert.checkedAtUtc() + "\nTotal: " + cert.totalMatches()
                            + " (accesibles: " + cert.accessibleMatches() + ", restringidas: " + cert.restrictedMatches() + ")",
                            cert.certificateSha256());
                }
                pdf.add(certTable);
            }
            section(pdf, "5. Verificación Técnica de Integridad y Cadena de Custodia (audit_logs)");
            var integrity = payload.packageIntegrity();
            pdf.add(new Paragraph("Hash del paquete (" + integrity.algorithm() + "): " + integrity.sha256Hash(), font(9, true)));
            pdf.add(new Paragraph(integrity.disclaimer(), font(9, false)));
            var chain = payload.chainOfCustody();
            pdf.add(new Paragraph(chain.status() + " · " + chain.detail(), font(11, true)));
            pdf.add(new Paragraph("Algoritmo: SHA-256\nGénesis: " + chain.genesisHash() + "\nHash raíz: " + chain.rootHash()
                    + "\nHash final: " + chain.finalHash() + "\nEnlaces verificados: " + chain.verifiedCount() + " / " + chain.totalEntries(), font(9, false)));
            PdfPTable sequence = table("Secuencia / evento UTC", "Previous hash / current hash");
            for (AuditEntry entry : chain.entries()) {
                row(sequence, entry.chainSeq() + " · " + (entry.proofOnly() ? "Compromiso de otro recurso (detalles reservados)" : entry.action())
                        + "\n" + entry.createdAtUtc(), entry.previousHash() + "\n" + entry.currentHash());
            }
            pdf.add(sequence);
            for (String limitation : payload.limitations()) pdf.add(new Paragraph(limitation, font(9, false)));
        } finally {
            pdf.close();
        }
        return output.toByteArray();
    }

    private DossierExportPayload collect(UUID expedienteId, String format) {
        var scope = TenantContext.get().orElseThrow(() -> new AccessDeniedException("Se requiere una sesión con TenantScope."));
        var principal = new OmegaPrincipal(scope.userId(), scope.tenantId(), "", scope.role(), true, scope.mfaAt());
        var expediente = authorization.requireReadAccess(principal, expedienteId);
        if (mfaPolicy != null) {
            mfaPolicy.requireRecentMfaIfOrganizationalLegal(principal);
        }
        var evidence = documents.findAllByTenantIdAndExpedienteIdOrderByCreatedAtDesc(scope.tenantId(), expedienteId).stream()
                .map(doc -> new EvidenceItem(doc.getId(), "Documento " + doc.getId(), doc.getSha256Hash(), doc.getStatus().name(),
                        expediente.getClassification().name(), doc.getTotalPages(), doc.getEmbeddingModel(), doc.getCreatedAt())).toList();
        Instant exportedAt = Instant.now();
        // record() holds the tenant advisory lock until this snapshot and its export transaction complete.
        audit.record(scope.tenantId(), scope.userId(), "EXPORT_FORENSIC_DOSSIER", "EXPEDIENTE", expedienteId.toString(),
                Map.of("format", format, "exportedAtUtc", exportedAt.toString(), "documentCount", evidence.size()));
        List<AuditLogEntity> sequence = logs.findAllByTenantIdOrderByChainSeqAsc(scope.tenantId());
        var verification = audit.verifyEntries(scope.tenantId(), sequence);
        Set<String> documentIds = evidence.stream().map(e -> String.valueOf(e.documentId())).collect(Collectors.toSet());
        List<AuditEntry> exportedEntries = new ArrayList<>();
        List<FindingItem> findings = new ArrayList<>();
        for (AuditLogEntity entry : sequence) {
            JsonNode metadata = readMetadata(entry.getMetadataJson());
            JsonNode safeMetadata = mapper.valueToTree(com.omega.platform.service.AuditMetadataPolicy.sanitize(
                    mapper.convertValue(metadata, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {})));
            boolean safeToDisclose = metadata.equals(safeMetadata);
            boolean relevant = ("EXPEDIENTE".equals(entry.getResourceType()) && expedienteId.toString().equals(entry.getResourceId()))
                    || ("DOCUMENT".equals(entry.getResourceType()) && documentIds.contains(entry.getResourceId()))
                    || expedienteId.toString().equals(metadata.path("expedienteId").asText());
            exportedEntries.add(new AuditEntry(entry.getChainSeq(), entry.getId(), entry.getTenantId(),
                    relevant ? entry.getActorUserId() : null, relevant ? entry.getAction() : null,
                    relevant ? entry.getResourceType() : null, relevant ? entry.getResourceId() : null,
                    relevant && safeToDisclose ? entry.getMetadataJson() : null,
                    entry.getPreviousHash(), entry.getCurrentHash(), entry.getCreatedAt(), !relevant || !safeToDisclose));
            if (relevant && (entry.getAction().contains("FORENSIC") && !entry.getAction().startsWith("EXPORT_")
                    || entry.getAction().startsWith("CONTAINMENT_"))) {
                findings.add(new FindingItem(entry.getId(), entry.getAction(), entry.getCreatedAt(), explanation(entry.getAction(), safeMetadata), safeMetadata));
            }
        }
        String risk = findings.stream().map(f -> f.technicalEvidence().path("riskLevel").asText("UNKNOWN"))
                .max(java.util.Comparator.comparingInt(ForensicDossierExportService::riskRank)).orElse("UNKNOWN");
        if (findings.stream().anyMatch(f -> f.technicalEvidence().path("totalMatches").asInt() > 0) && riskRank(risk) < 3) risk = "HIGH";
        String summary = evidence.size() + " documento(s) y " + findings.size() + " evento(s) forense(s) registrados. "
                + (riskRank(risk) >= 3 ? "Existen señales que requieren revisión especializada. " : "Los datos registrados no bastan para certificar ausencia de compromiso. ")
                + (verification.valid() ? "La cadena almacenada coincide con sus hashes al exportar." : "Se detectó una inconsistencia en la cadena: no debe tratarse como evidencia íntegra.");
        var activePermissions = permissions == null
                ? List.<PermissionItem>of()
                : permissions.findAllByTenantIdAndExpedienteIdOrderByGrantedAtAsc(scope.tenantId(), expedienteId).stream()
                        .map(p -> new PermissionItem(p.getUserId(), p.getPermission().name(), p.getGrantedAt()))
                        .toList();
        var chain = new ChainOfCustody(verification.valid() ? "CHAIN_VALID" : "CHAIN_COMPROMISED", "SHA-256",
                AuditLogService.GENESIS_HASH, sequence.isEmpty() ? AuditLogService.GENESIS_HASH : sequence.getFirst().getCurrentHash(),
                sequence.isEmpty() ? AuditLogService.GENESIS_HASH : sequence.getLast().getCurrentHash(), verification.verifiedCount(),
                sequence.size(), verification.brokenEntryId(), verification.detail(), List.copyOf(exportedEntries));
        var caseMeta = new CaseMetadata(expedienteId, scope.tenantId(), "Expediente " + expedienteId, expediente.getClassification().name(), expediente.getCreatedAt(),
                expediente.getCaseReference(), expediente.getStatus() == null ? null : expediente.getStatus().name(), expediente.getClientName(),
                expediente.getCounterpartyName(), expediente.getCourtName(), expediente.getProcessType(), expediente.getCaseStage());
        var caseParties = partyService == null
                ? List.<CasePartyItem>of()
                : partyService.listParties(scope.tenantId(), expedienteId).stream()
                        .map(p -> new CasePartyItem(p.id(), p.partyRole(), p.displayName(), p.primary()))
                        .toList();
        var conflictCertificates = conflictService == null
                ? List.<ConflictCertificateItem>of()
                : conflictService.listCertificates(scope.tenantId(), expedienteId).stream()
                        .map(c -> new ConflictCertificateItem(
                                c.id(), c.actorUserId(), c.totalMatches(), c.accessibleMatches(),
                                c.restrictedMatches(), c.ethicalWallApplied(), c.certificateSha256(), c.checkedAt()))
                        .toList();
        String pkgHash = computePackageHash(caseMeta, evidence, activePermissions, caseParties, conflictCertificates, chain.finalHash(), exportedAt);
        var packageIntegrity = new PackageIntegrity("SHA-256", pkgHash,
                "Verificación técnica de integridad del paquete exportado; no constituye firma electrónica ni acredita valor probatorio legal.");
        return new DossierExportPayload("omega-dossier-v3", exportedAt,
                caseMeta,
                risk, summary, evidence, List.copyOf(findings), activePermissions, caseParties, conflictCertificates,
                packageIntegrity, chain, List.of(
                "Informe automatizado de OMEGA: verificación técnica de integridad; no constituye firma electrónica, certificación jurídica ni sello de tiempo de una autoridad externa.",
                "CHAIN_VALID verifica la consistencia del snapshot almacenado; no demuestra autenticidad del archivo original ni detecta una reescritura completa de la cadena o eliminación de su cola sin un anclaje externo previo.",
                "Se verifica toda la cadena del tenant en orden chain_seq. Los registros de otros recursos se incluyen solo como compromisos hash, sin metadatos privados; no se pueden recalcular externamente sin acceso autorizado al registro original.",
                "Los SHA-256 de documentos son los registrados al ingresar; el original no se conserva en el servidor bajo política Zero-Retention y no se ha vuelto a medir durante esta exportación. El hash SHA-256 ofrece verificación técnica de integridad, pero NO reemplaza la custodia ni la presentación del documento original conservado localmente."));
    }

    static String computePackageHash(CaseMetadata meta, List<EvidenceItem> evidence,
            List<PermissionItem> permissions, String chainFinalHash, Instant exportedAt) {
        return computePackageHash(meta, evidence, permissions, List.of(), List.of(), chainFinalHash, exportedAt);
    }

    static String computePackageHash(CaseMetadata meta, List<EvidenceItem> evidence,
            List<PermissionItem> permissions, List<CasePartyItem> caseParties,
            List<ConflictCertificateItem> conflictCertificates, String chainFinalHash, Instant exportedAt) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            updateFrame(md, String.valueOf(meta.expedienteId()));
            updateFrame(md, String.valueOf(meta.tenantId()));
            updateFrame(md, meta.title());
            updateFrame(md, meta.classification());
            updateFrame(md, exportedAt == null ? null : exportedAt.toString());
            updateFrame(md, meta.caseReference());
            updateFrame(md, meta.status());
            updateFrame(md, meta.clientName());
            updateFrame(md, meta.counterpartyName());
            updateFrame(md, meta.courtName());
            updateFrame(md, meta.processType());
            updateFrame(md, meta.caseStage());
            updateFrame(md, String.valueOf(evidence.size()));
            for (EvidenceItem e : evidence) {
                updateFrame(md, String.valueOf(e.documentId()));
                updateFrame(md, e.sha256Hash());
                updateFrame(md, e.status());
            }
            updateFrame(md, String.valueOf(permissions.size()));
            for (PermissionItem p : permissions) {
                updateFrame(md, String.valueOf(p.userId()));
                updateFrame(md, p.permission());
            }
            updateFrame(md, String.valueOf(caseParties.size()));
            for (CasePartyItem cp : caseParties) {
                updateFrame(md, String.valueOf(cp.id()));
                updateFrame(md, cp.partyRole());
                updateFrame(md, cp.displayName());
            }
            updateFrame(md, String.valueOf(conflictCertificates.size()));
            for (ConflictCertificateItem cc : conflictCertificates) {
                updateFrame(md, String.valueOf(cc.id()));
                updateFrame(md, cc.certificateSha256());
            }
            updateFrame(md, chainFinalHash);
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception ex) {
            throw new IllegalStateException("DOSSIER_PACKAGE_HASH_FAILED", ex);
        }
    }

    private static void updateFrame(MessageDigest md, String value) {
        if (value == null) {
            md.update("-1;".getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        md.update((bytes.length + ":").getBytes(StandardCharsets.US_ASCII));
        md.update(bytes);
        md.update((byte) ';');
    }

    private JsonNode readMetadata(String raw) {
        try { JsonNode value = mapper.readTree(raw); return value != null && value.isObject() ? value : mapper.createObjectNode().put("unreadableMetadata", true); }
        catch (Exception ex) { return mapper.createObjectNode().put("unreadableMetadata", true); }
    }

    private static String orNone(String value) { return value == null || value.isBlank() ? "No registrado" : value; }

    private static int riskRank(String risk) {
        return switch (risk) { case "CRITICAL" -> 4; case "HIGH" -> 3; case "MEDIUM" -> 2; case "LOW" -> 1; default -> 0; };
    }

    private static String explanation(String action, JsonNode metadata) {
        if (action.startsWith("CONTAINMENT_")) return "Acción de protección registrada. Estado informado: " + metadata.path("result").asText("No consta resultado final") + ".";
        if (metadata.path("totalMatches").asInt() > 0) return "El análisis registró coincidencias con indicadores; requieren correlación técnica y revisión especializada.";
        return "Se ejecutó una comprobación forense. El detalle disponible está limitado a los campos persistidos en auditoría; cero coincidencias no acredita un equipo limpio.";
    }

    private static Font font(int size, boolean bold) { return FontFactory.getFont(FontFactory.HELVETICA, size, bold ? Font.BOLD : Font.NORMAL); }
    private static void section(Document pdf, String title) { Paragraph heading = new Paragraph(title, font(13, true)); heading.setSpacingBefore(18); heading.setSpacingAfter(8); pdf.add(heading); }
    private static PdfPTable table(String first, String second) {
        PdfPTable table = new PdfPTable(2); table.setWidthPercentage(100); table.setHeaderRows(1);
        table.setWidths(new float[]{32, 68});
        for (String heading : List.of(first, second)) { PdfPCell cell = new PdfPCell(new Phrase(heading, font(10, true))); cell.setPadding(7); cell.setBackgroundColor(new Color(235, 238, 242)); table.addCell(cell); }
        return table;
    }
    private static void row(PdfPTable table, String first, String second) {
        PdfPCell label = new PdfPCell(new Phrase(first, font(9, false))); label.setPadding(6); table.addCell(label);
        PdfPCell hash = new PdfPCell(new Phrase(second, FontFactory.getFont(FontFactory.COURIER, 8.5f))); hash.setPadding(6); table.addCell(hash);
    }

    public record DossierExportPayload(String schemaVersion, Instant exportedAtUtc, CaseMetadata caseMetadata, String riskLevel,
            String executiveSummary, List<EvidenceItem> evidence, List<FindingItem> findings,
            List<PermissionItem> activePermissions, List<CasePartyItem> caseParties,
            List<ConflictCertificateItem> conflictCertificates, PackageIntegrity packageIntegrity,
            ChainOfCustody chainOfCustody, List<String> limitations) {}
    public record CasePartyItem(UUID id, String partyRole, String displayName, boolean primary) {}
    public record ConflictCertificateItem(UUID id, UUID actorUserId, int totalMatches, int accessibleMatches,
            int restrictedMatches, boolean ethicalWallApplied, String certificateSha256, Instant checkedAtUtc) {}
    public record PermissionItem(UUID userId, String permission, Instant grantedAtUtc) {}
    public record PackageIntegrity(String algorithm, String sha256Hash, String disclaimer) {}
    public record CaseMetadata(UUID expedienteId, UUID tenantId, String title, String classification, Instant createdAtUtc,
            String caseReference, String status, String clientName, String counterpartyName, String courtName,
            String processType, String caseStage) {}
    public record EvidenceItem(UUID documentId, String originalFilename, String sha256Hash, String status, String classification,
            int totalPages, String embeddingModel, Instant createdAtUtc) {}
    public record FindingItem(UUID auditEntryId, String action, Instant createdAtUtc, String explanation, JsonNode technicalEvidence) {}
    public record AuditEntry(Long chainSeq, UUID id, UUID tenantId, UUID actorUserId, String action, String resourceType,
            String resourceId, String metadataJson, String previousHash, String currentHash, Instant createdAtUtc, boolean proofOnly) {}
    public record ChainOfCustody(String status, String algorithm, String genesisHash, String rootHash, String finalHash,
            int verifiedCount, int totalEntries, UUID brokenEntryId, String detail, List<AuditEntry> entries) {}
}
