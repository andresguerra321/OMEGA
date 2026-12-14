package com.omega.platform.service;

import com.omega.platform.domain.*;
import com.omega.platform.repository.*;
import com.omega.platform.security.*;
import com.omega.platform.ingest.DocumentIngestionService;
import com.omega.platform.web.dto.ExpedienteDtos.DocumentMetadataResponse;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LegalCaseService {
    private final ExpedienteRepository cases;
    private final DocumentRepository documents;
    private final DocumentChunkRepository chunks;
    private final ExpedientePermissionRepository permissions;
    private final AuditLogRepository logs;
    private final AuditLogService audit;
    private final ExpedienteAuthorizationService authorization;
    private final LegalCasePartyService parties;

    public LegalCaseService(ExpedienteRepository cases, DocumentRepository documents, DocumentChunkRepository chunks,
            ExpedientePermissionRepository permissions, AuditLogRepository logs, AuditLogService audit,
            ExpedienteAuthorizationService authorization) {
        this(cases, documents, chunks, permissions, logs, audit, authorization, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public LegalCaseService(ExpedienteRepository cases, DocumentRepository documents, DocumentChunkRepository chunks,
            ExpedientePermissionRepository permissions, AuditLogRepository logs, AuditLogService audit,
            ExpedienteAuthorizationService authorization, LegalCasePartyService parties) {
        this.cases=cases; this.documents=documents; this.chunks=chunks; this.permissions=permissions;
        this.logs=logs; this.audit=audit; this.authorization=authorization; this.parties=parties;
    }

    public static final Set<String> ALLOWED_PROCESS_TYPES = Set.of(
            "CIVIL", "LABORAL", "PENAL", "FAMILIA", "ADMINISTRATIVO", "COMERCIAL", "OTRO");

    public static final Map<String, List<String>> SUGGESTED_STAGES = Map.of(
            "CIVIL", List.of("Demanda", "Admisión", "Contestación", "Audiencia inicial", "Pruebas", "Alegatos", "Sentencia", "Apelación", "Ejecución"),
            "LABORAL", List.of("Reclamación previa", "Demanda", "Conciliación", "Pruebas", "Alegatos", "Sentencia", "Apelación"),
            "PENAL", List.of("Indagación", "Imputación", "Acusación", "Preparatoria", "Juicio oral", "Sentencia", "Apelación"),
            "FAMILIA", List.of("Conciliación", "Demanda", "Medidas provisionales", "Audiencia", "Sentencia", "Seguimiento"),
            "ADMINISTRATIVO", List.of("Vía gubernativa", "Demanda", "Audiencia inicial", "Pruebas", "Alegatos", "Sentencia", "Segunda instancia"),
            "COMERCIAL", List.of("Precontractual", "Reclamación", "Arbitraje / Demanda", "Pruebas", "Laudo / Sentencia", "Ejecución"),
            "OTRO", List.of("Inicio", "Trámite", "Pruebas", "Decisión", "Cierre")
    );

    public record CaseView(UUID id, UUID ownerUserId, String title, ClassificationLevel classification,
            String description, String reference, ExpedienteStatus status, Instant createdAt, Instant updatedAt,
            boolean canWrite, boolean canManagePermissions,
            String clientName, String counterpartyName, String courtName, String processType, String caseStage) {
        public CaseView(UUID id, UUID ownerUserId, String title, ClassificationLevel classification,
                String description, String reference, ExpedienteStatus status, Instant createdAt, Instant updatedAt,
                boolean canWrite, boolean canManagePermissions) {
            this(id, ownerUserId, title, classification, description, reference, status, createdAt, updatedAt,
                    canWrite, canManagePermissions, null, null, null, null, null);
        }
    }
    public record UpdateCase(@NotBlank @Size(min=3,max=255) String title, @NotNull ClassificationLevel classification,
            @Size(max=10000) String description, @Size(max=160) String reference, @NotNull ExpedienteStatus status,
            @Size(max=200) String clientName, @Size(max=200) String counterpartyName, @Size(max=200) String courtName,
            @Pattern(regexp="CIVIL|LABORAL|PENAL|FAMILIA|ADMINISTRATIVO|COMERCIAL|OTRO",
                    message="Tipo de proceso inválido") String processType,
            @Size(max=60) String caseStage) {
        public UpdateCase {
            title = title == null ? null : title.strip();
            description = description == null ? "" : description.strip();
            reference = reference == null ? "" : reference.strip();
            clientName = normalizeOptional(clientName);
            counterpartyName = normalizeOptional(counterpartyName);
            courtName = normalizeOptional(courtName);
            processType = normalizeProcessType(processType);
            caseStage = normalizeOptional(caseStage);
        }
        public UpdateCase(String title, ClassificationLevel classification, String description, String reference,
                ExpedienteStatus status) {
            this(title, classification, description, reference, status, null, null, null, null, null);
        }
    }
    public record PageView<T>(List<T> content, int page, int size, long totalElements, int totalPages) {
        static <T> PageView<T> of(Page<T> value) {
            return new PageView<>(value.getContent(), value.getNumber(), value.getSize(), value.getTotalElements(), value.getTotalPages());
        }
    }
    public record DocumentView(DocumentMetadataResponse metadata, String format, String failureCode, String reason) {}
    public record Fragment(UUID id, int order, String text, String section) {}
    public record TextPage(UUID documentId, int pageNumber, List<Fragment> fragments) {}
    public record Activity(UUID id, Long sequence, UUID actorUserId, String action, String resourceType,
            String resourceId, String metadataJson, String hash, Instant createdAt) {}

    public static String normalizeOptional(String raw) {
        if (raw == null) return null;
        String stripped = raw.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    public static String normalizeProcessType(String raw) {
        String normalized = normalizeOptional(raw);
        return normalized == null ? null : normalized.toUpperCase(Locale.ROOT);
    }

    public static void applyCaseSheet(ExpedienteEntity target, String clientName, String counterpartyName,
            String courtName, String processType, String caseStage) {
        String cleanClient = requireNoControlChars(requireMaxLength(normalizeOptional(clientName), 200, "clientName"), "clientName", false);
        String cleanCounterparty = requireNoControlChars(requireMaxLength(normalizeOptional(counterpartyName), 200, "counterpartyName"), "counterpartyName", false);
        String cleanCourt = requireNoControlChars(requireMaxLength(normalizeOptional(courtName), 200, "courtName"), "courtName", false);
        String cleanProcessType = normalizeProcessType(processType);
        if (cleanProcessType != null && !ALLOWED_PROCESS_TYPES.contains(cleanProcessType)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Tipo de proceso inválido.");
        }
        String cleanStage = requireNoControlChars(requireMaxLength(normalizeOptional(caseStage), 60, "caseStage"), "caseStage", false);
        target.setClientName(cleanClient);
        target.setCounterpartyName(cleanCounterparty);
        target.setCourtName(cleanCourt);
        target.setProcessType(cleanProcessType);
        target.setCaseStage(cleanStage);
    }

    public static String requireNoControlChars(String value, String field, boolean allowMultiline) {
        if (value == null) return null;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean allowedWhitespace = allowMultiline && (c == '\n' || c == '\r' || c == '\t');
            if ((c < 0x20 || c == 0x7F) && !allowedWhitespace) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST,
                        "El campo " + field + " contiene caracteres de control no permitidos.");
            }
        }
        return value;
    }

    private static String requireMaxLength(String value, int max, String field) {
        if (value != null && value.length() > max) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "El campo " + field + " excede " + max + " caracteres.");
        }
        return value;
    }

    @Transactional(readOnly=true)
    public PageView<CaseView> list(OmegaPrincipal actor, int page, int size, String search,
            ExpedienteStatus status, ClassificationLevel classification, String order) {
        return list(actor, page, size, search, status, classification, order, null, null, null, null);
    }

    @Transactional(readOnly=true)
    public PageView<CaseView> list(OmegaPrincipal actor, int page, int size, String search,
            ExpedienteStatus status, ClassificationLevel classification, String order,
            String processType, String caseStage, String courtName, String party) {
        String cleanSearch = search == null ? "" : search.strip();
        String cleanProcess = normalizeProcessType(processType);
        if (cleanProcess != null && !ALLOWED_PROCESS_TYPES.contains(cleanProcess)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Tipo de proceso inválido.");
        }
        String cleanStage = caseStage == null ? "" : requireNoControlChars(caseStage.strip(), "caseStage", false);
        String cleanCourt = courtName == null ? "" : requireNoControlChars(courtName.strip(), "courtName", false);
        String cleanParty = party == null ? "" : requireNoControlChars(party.strip(), "party", false);
        String partyNorm = cleanParty.isEmpty() ? "" : LegalNameNormalizer.normalize(cleanParty);
        String partyLike = partyNorm.isEmpty() ? "" : "%" + LegalNameNormalizer.escapeLikeLiteral(partyNorm) + "%";

        boolean hasSheetFilters = cleanProcess != null || !cleanStage.isEmpty() || !cleanCourt.isEmpty() || !partyLike.isEmpty();
        if (!hasSheetFilters) {
            String field = switch (order) { case "title" -> "title"; case "created" -> "createdAt"; default -> "updatedAt"; };
            Sort sort = Sort.by(field.equals("title") ? Sort.Direction.ASC : Sort.Direction.DESC, field).and(Sort.by("id"));
            return PageView.of(cases.searchAccessible(actor.tenantId(), actor.userId(), actor.role()==Role.ADMIN,
                    cleanSearch, status, classification, page(page,size,sort)).map(value -> view(actor,value)));
        }
        String nativeField = switch (order) { case "title" -> "title"; case "created" -> "created_at"; default -> "updated_at"; };
        Sort nativeSort = Sort.by(nativeField.equals("title") ? Sort.Direction.ASC : Sort.Direction.DESC, nativeField).and(Sort.by("id"));
        return PageView.of(cases.searchAccessibleWithSheetFilters(
                actor.tenantId(), actor.userId(), actor.role() == Role.ADMIN,
                cleanSearch,
                status == null ? null : status.name(),
                classification == null ? null : classification.name(),
                cleanProcess, cleanStage, cleanCourt, partyLike,
                page(page, size, nativeSort)
        ).map(value -> view(actor, value)));
    }

    @Transactional
    public CaseView create(OmegaPrincipal actor, UpdateCase request) {
        String cleanTitle = requireNoControlChars(request.title().strip(), "title", false);
        String cleanDesc = requireNoControlChars(request.description()==null ? "" : request.description().strip(), "description", true);
        String cleanRef = requireNoControlChars(request.reference()==null ? "" : request.reference().strip(), "reference", false);
        var value=new ExpedienteEntity(actor.tenantId(),actor.userId(),cleanTitle,request.classification());
        value.setDescription(cleanDesc);
        value.setCaseReference(cleanRef); value.setStatus(request.status());
        applyCaseSheet(value, request.clientName(), request.counterpartyName(), request.courtName(),
                request.processType(), request.caseStage());
        cases.saveAndFlush(value);
        if (parties != null) {
            parties.syncPrimaryParties(actor.tenantId(), value.getId(), value.getClientName(), value.getCounterpartyName());
        }
        audit.record(actor.tenantId(),actor.userId(),"EXPEDIENTE_CREATED","EXPEDIENTE",value.getId().toString(),
                Map.of("classification",value.getClassification().name(),"status",value.getStatus().name()));
        return view(actor,value);
    }

    @Transactional
    public CaseView metadata(OmegaPrincipal actor, UUID id) {
        var value=authorization.requireReadAccess(actor,id);
        audit.record(actor.tenantId(),actor.userId(),"EXPEDIENTE_VIEWED","EXPEDIENTE",id.toString(),Map.of());
        return view(actor,value);
    }

    @Transactional
    public CaseView update(OmegaPrincipal actor, UUID id, UpdateCase request) {
        var value=authorization.requireWriteAccess(actor,id);
        String cleanTitle = requireNoControlChars(request.title().strip(), "title", false);
        String cleanDesc = requireNoControlChars(request.description()==null ? "" : request.description().strip(), "description", true);
        String cleanRef = requireNoControlChars(request.reference()==null ? "" : request.reference().strip(), "reference", false);

        List<String> changedFields = new ArrayList<>();
        if (!Objects.equals(value.getTitle(), cleanTitle)) changedFields.add("title");
        if (!Objects.equals(value.getClassification(), request.classification())) changedFields.add("classification");
        if (!Objects.equals(value.getDescription(), cleanDesc)) changedFields.add("description");
        if (!Objects.equals(value.getCaseReference(), cleanRef)) changedFields.add("reference");
        if (!Objects.equals(value.getStatus(), request.status())) changedFields.add("status");
        String prevClient = value.getClientName();
        String prevCounterparty = value.getCounterpartyName();
        String prevCourt = value.getCourtName();
        String prevProcess = value.getProcessType();
        String prevStage = value.getCaseStage();

        value.setTitle(cleanTitle); value.setClassification(request.classification());
        value.setDescription(cleanDesc);
        value.setCaseReference(cleanRef); value.setStatus(request.status());
        applyCaseSheet(value, request.clientName(), request.counterpartyName(), request.courtName(),
                request.processType(), request.caseStage());

        if (!Objects.equals(prevClient, value.getClientName())) changedFields.add("clientName");
        if (!Objects.equals(prevCounterparty, value.getCounterpartyName())) changedFields.add("counterpartyName");
        if (!Objects.equals(prevCourt, value.getCourtName())) changedFields.add("courtName");
        if (!Objects.equals(prevProcess, value.getProcessType())) changedFields.add("processType");
        if (!Objects.equals(prevStage, value.getCaseStage())) changedFields.add("caseStage");

        cases.saveAndFlush(value);
        if (parties != null) {
            parties.syncPrimaryParties(actor.tenantId(), value.getId(), value.getClientName(), value.getCounterpartyName());
        }
        // L3 (W1): Auditoría registra únicamente los nombres de campos modificados, nunca valores en claro.
        audit.record(actor.tenantId(),actor.userId(),"EXPEDIENTE_UPDATED","EXPEDIENTE",id.toString(),
                Map.of("status",value.getStatus().name(),"changedFields",List.copyOf(changedFields)));
        return view(actor,value);
    }

    private CaseView view(OmegaPrincipal actor, ExpedienteEntity value) {
        boolean manages=actor.role()==Role.ADMIN || value.getOwnerUserId().equals(actor.userId());
        boolean writes=manages || permissions.findByTenantIdAndExpedienteIdAndUserId(actor.tenantId(),value.getId(),actor.userId())
                .map(grant -> grant.getPermission()==ExpedientePermissionLevel.WRITE).orElse(false);
        return new CaseView(value.getId(),value.getOwnerUserId(),value.getTitle(),value.getClassification(),value.getDescription(),
                value.getCaseReference(),value.getStatus(),value.getCreatedAt(),value.getUpdatedAt(),writes,manages,
                value.getClientName(),value.getCounterpartyName(),value.getCourtName(),value.getProcessType(),value.getCaseStage());
    }

    @Transactional(readOnly=true)
    public PageView<DocumentView> documents(OmegaPrincipal actor, UUID id, int page, int size) {
        authorization.requireReadAccess(actor,id);
        return PageView.of(documents.findAllByTenantIdAndExpedienteId(actor.tenantId(),id,
                page(page,size,Sort.by(Sort.Direction.DESC,"createdAt").and(Sort.by("id")))).map(this::documentView));
    }

    @Transactional
    public DocumentView document(OmegaPrincipal actor, UUID id, UUID documentId) {
        var document=requireDocument(actor,id,documentId);
        audit.record(actor.tenantId(),actor.userId(),"DOCUMENT_VIEWED","EXPEDIENTE",id.toString(),Map.of("documentId",documentId.toString()));
        return documentView(document);
    }

    private DocumentView documentView(DocumentEntity value) {
        String reason=value.getFailureCode()==null ? "" : switch(value.getFailureCode()) {
            case "UNSAFE_PDF" -> "El PDF contiene elementos activos que no podemos aceptar.";
            case "TEXT_UNAVAILABLE" -> "No se pudo extraer texto. Revisa que el OCR esté disponible y el documento sea legible.";
            case "TEMP_DELETE_FAILED" -> "No se pudo completar la limpieza temporal. Contacta al administrador.";
            case "INDEXER_UNAVAILABLE" -> "El modelo de indexación no responde. Revisa su conexión y disponibilidad en Cuenta, en la sección de IA.";
            default -> "No se pudo procesar el documento. Revisa el formato y vuelve a intentarlo.";
        };
        return new DocumentView(DocumentIngestionService.toMetadataResponse(value),value.getDocumentFormat(),value.getFailureCode(),reason);
    }

    @Transactional
    public TextPage text(OmegaPrincipal actor, UUID id, UUID documentId, int pageNumber) {
        var document=requireDocument(actor,id,documentId);
        if(pageNumber<1 || pageNumber>document.getTotalPages()) throw new ResourceNotFoundException("Página no disponible");
        var fragments=chunks.findAllByTenantIdAndDocumentIdAndPageNumberOrderByChunkOrderAsc(actor.tenantId(),documentId,pageNumber)
                .stream().map(value -> new Fragment(value.getId(),value.getChunkOrder(),value.getContent(),value.getSectionTitle())).toList();
        audit.record(actor.tenantId(),actor.userId(),"DOCUMENT_TEXT_VIEWED","EXPEDIENTE",id.toString(),
                Map.of("documentId",documentId.toString(),"pageNumber",pageNumber));
        return new TextPage(documentId,pageNumber,fragments);
    }

    @Transactional(readOnly=true)
    public PageView<Activity> activity(OmegaPrincipal actor, UUID id, int page, int size) {
        authorization.requireReadAccess(actor,id);
        return PageView.of(logs.findCaseActivity(actor.tenantId(),id.toString(),page(page,size,Sort.unsorted())).map(value ->
                new Activity(value.getId(),value.getChainSeq(),value.getActorUserId(),value.getAction(),value.getResourceType(),
                        value.getResourceId(),audit.metadataForDisclosure(value.getMetadataJson()),value.getCurrentHash(),value.getCreatedAt())));
    }

    private DocumentEntity requireDocument(OmegaPrincipal actor, UUID id, UUID documentId) {
        authorization.requireReadAccess(actor,id);
        return documents.findByIdAndTenantId(documentId,actor.tenantId()).filter(value -> value.getExpedienteId().equals(id))
                .orElseThrow(() -> new ResourceNotFoundException("Documento no encontrado"));
    }
    private static PageRequest page(int page,int size,Sort sort) { return PageRequest.of(Math.max(0,page),Math.max(1,Math.min(100,size)),sort); }
}
