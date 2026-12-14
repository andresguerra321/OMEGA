package com.omega.platform.service;

import com.omega.platform.security.ExpedienteAuthorizationService;
import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.security.Role;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Matriz Hechos-Pruebas (L5 · F3).
 * - Aislamiento estricto por (tenant_id, expediente_id).
 * - Bloqueo optimista mediante columna version (409 Conflict ante colisión).
 * - Rol CLIENT bloqueado para toda operación de escritura (403 Forbidden).
 * - Alertas orientativas de autenticidad por tipo de prueba sin prometer valor probatorio.
 */
@Service
public class LegalFactEvidenceMatrixService {

    public static final Set<String> ALLOWED_FACT_STATUSES = Set.of("DRAFT", "VERIFIED", "DISPUTED");
    public static final Set<String> ALLOWED_EVIDENCE_TYPES = Set.of(
            "DOCUMENTO_PUBLICO",
            "DOCUMENTO_PRIVADO",
            "MENSAJE_DIGITAL",
            "CORREO",
            "AUDIO_VIDEO",
            "TESTIMONIO",
            "PERITAJE",
            "OTRO"
    );

    private final ExpedienteAuthorizationService authorization;
    private final JdbcTemplate jdbc;
    private final AuditLogService audit;

    public LegalFactEvidenceMatrixService(
            ExpedienteAuthorizationService authorization,
            JdbcTemplate jdbc,
            AuditLogService audit
    ) {
        this.authorization = authorization;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public MatrixResponse getMatrix(OmegaPrincipal actor, UUID expedienteId) {
        authorization.requireReadAccess(actor, expedienteId);
        UUID tenantId = actor.tenantId();

        List<FactItem> facts = jdbc.query("""
                SELECT id, fact_order, statement, event_date, disputed, status, version, updated_at
                  FROM omega_rag.legal_facts
                 WHERE tenant_id = ? AND expediente_id = ?
                 ORDER BY fact_order ASC, created_at ASC, id ASC
                """, (rs, rowNum) -> new FactItem(
                rs.getObject("id", UUID.class),
                rs.getInt("fact_order"),
                rs.getString("statement"),
                rs.getDate("event_date") == null ? null : rs.getDate("event_date").toLocalDate(),
                rs.getBoolean("disputed"),
                rs.getString("status"),
                rs.getLong("version"),
                rs.getTimestamp("updated_at").toInstant()
        ), tenantId, expedienteId);

        List<EvidenceItem> evidence = jdbc.query("""
                SELECT id, document_id, title, evidence_type, page_ref, authenticity_note, version, updated_at
                  FROM omega_rag.legal_evidence
                 WHERE tenant_id = ? AND expediente_id = ?
                 ORDER BY created_at ASC, id ASC
                """, (rs, rowNum) -> {
            String type = rs.getString("evidence_type");
            UUID docId = rs.getObject("document_id", UUID.class);
            return new EvidenceItem(
                    rs.getObject("id", UUID.class),
                    docId,
                    rs.getString("title"),
                    type,
                    rs.getString("page_ref"),
                    rs.getString("authenticity_note"),
                    authenticityAlertFor(type, docId != null),
                    rs.getLong("version"),
                    rs.getTimestamp("updated_at").toInstant()
            );
        }, tenantId, expedienteId);

        List<LinkItem> links = jdbc.query("""
                SELECT fact_id, evidence_id, relation_note, created_at
                  FROM omega_rag.legal_fact_evidence
                 WHERE tenant_id = ? AND expediente_id = ?
                 ORDER BY created_at ASC
                """, (rs, rowNum) -> new LinkItem(
                rs.getObject("fact_id", UUID.class),
                rs.getObject("evidence_id", UUID.class),
                rs.getString("relation_note"),
                rs.getTimestamp("created_at").toInstant()
        ), tenantId, expedienteId);

        Set<UUID> linkedFacts = new LinkedHashSet<>();
        Set<UUID> linkedEvidence = new LinkedHashSet<>();
        for (LinkItem l : links) {
            linkedFacts.add(l.factId());
            linkedEvidence.add(l.evidenceId());
        }
        List<UUID> factsWithoutEvidence = facts.stream()
                .map(FactItem::id)
                .filter(id -> !linkedFacts.contains(id))
                .toList();
        List<UUID> evidenceWithoutFacts = evidence.stream()
                .map(EvidenceItem::id)
                .filter(id -> !linkedEvidence.contains(id))
                .toList();

        return new MatrixResponse(
                expedienteId,
                facts,
                evidence,
                links,
                new MatrixGaps(factsWithoutEvidence, evidenceWithoutFacts),
                "Matriz de apoyo jurídico; las alertas de autenticidad son orientativas y no sustituyen valoración probatoria jurisdiccional."
        );
    }

    @Transactional
    public FactItem createFact(OmegaPrincipal actor, UUID expedienteId, FactMutationRequest req) {
        requireLegalWriter(actor, expedienteId);
        String statement = validateStatement(req.statement());
        String status = normalizeFactStatus(req.status());
        int order = req.factOrder() == null ? 1 : Math.max(1, req.factOrder());
        boolean disputed = Boolean.TRUE.equals(req.disputed());
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();

        jdbc.update("""
                INSERT INTO omega_rag.legal_facts
                    (id, tenant_id, expediente_id, fact_order, statement, event_date, disputed, status, version,
                     created_by, updated_by, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?)
                """,
                id, actor.tenantId(), expedienteId, order, statement,
                req.eventDate() == null ? null : Date.valueOf(req.eventDate()),
                disputed, status, actor.userId(), actor.userId(),
                java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));

        if (audit != null) {
            audit.record(actor.tenantId(), actor.userId(), "LEGAL_FACT_CREATED", "EXPEDIENTE",
                    expedienteId.toString(), Map.of("factId", id.toString(), "status", status));
        }
        return new FactItem(id, order, statement, req.eventDate(), disputed, status, 0L, now);
    }

    @Transactional
    public FactItem updateFact(OmegaPrincipal actor, UUID expedienteId, UUID factId, FactMutationRequest req) {
        requireLegalWriter(actor, expedienteId);
        if (req.expectedVersion() == null || req.expectedVersion() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Se requiere expectedVersion para actualización optimista.");
        }
        String statement = validateStatement(req.statement());
        String status = normalizeFactStatus(req.status());
        int order = req.factOrder() == null ? 1 : Math.max(1, req.factOrder());
        boolean disputed = Boolean.TRUE.equals(req.disputed());
        Instant now = Instant.now();

        int updated = jdbc.update("""
                UPDATE omega_rag.legal_facts
                   SET fact_order = ?, statement = ?, event_date = ?, disputed = ?, status = ?,
                       version = version + 1, updated_by = ?, updated_at = ?
                 WHERE id = ? AND tenant_id = ? AND expediente_id = ? AND version = ?
                """,
                order, statement, req.eventDate() == null ? null : Date.valueOf(req.eventDate()),
                disputed, status, actor.userId(), java.sql.Timestamp.from(now),
                factId, actor.tenantId(), expedienteId, req.expectedVersion());

        if (updated == 0) {
            throw new ConflictException("El hecho fue modificado por otro usuario o no existe; recarga la matriz antes de guardar.");
        }
        if (audit != null) {
            audit.record(actor.tenantId(), actor.userId(), "LEGAL_FACT_UPDATED", "EXPEDIENTE",
                    expedienteId.toString(), Map.of("factId", factId.toString(), "newVersion", req.expectedVersion() + 1));
        }
        return new FactItem(factId, order, statement, req.eventDate(), disputed, status, req.expectedVersion() + 1, now);
    }

    @Transactional
    public void deleteFact(OmegaPrincipal actor, UUID expedienteId, UUID factId) {
        requireLegalWriter(actor, expedienteId);
        int deleted = jdbc.update(
                "DELETE FROM omega_rag.legal_facts WHERE id = ? AND tenant_id = ? AND expediente_id = ?",
                factId, actor.tenantId(), expedienteId);
        if (deleted == 0) {
            throw new ResourceNotFoundException("Hecho no encontrado en el expediente.");
        }
    }

    @Transactional
    public EvidenceItem createEvidence(OmegaPrincipal actor, UUID expedienteId, EvidenceMutationRequest req) {
        requireLegalWriter(actor, expedienteId);
        String title = LegalCaseService.requireNoControlChars(
                LegalCaseService.normalizeOptional(req.title()), "title", false);
        if (title == null || title.length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El título de la prueba debe tener entre 1 y 255 caracteres.");
        }
        String type = normalizeEvidenceType(req.evidenceType());
        String pageRef = LegalCaseService.requireNoControlChars(
                LegalCaseService.normalizeOptional(req.pageRef()), "pageRef", false);
        if (pageRef != null && pageRef.length() > 64) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "pageRef excede 64 caracteres.");
        }
        String note = LegalCaseService.requireNoControlChars(
                LegalCaseService.normalizeOptional(req.authenticityNote()), "authenticityNote", true);

        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO omega_rag.legal_evidence
                    (id, tenant_id, expediente_id, document_id, title, evidence_type, page_ref, authenticity_note,
                     version, created_by, updated_by, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?)
                """,
                id, actor.tenantId(), expedienteId, req.documentId(), title, type, pageRef, note,
                actor.userId(), actor.userId(), java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));

        if (audit != null) {
            audit.record(actor.tenantId(), actor.userId(), "LEGAL_EVIDENCE_CREATED", "EXPEDIENTE",
                    expedienteId.toString(), Map.of("evidenceId", id.toString(), "evidenceType", type));
        }
        return new EvidenceItem(
                id, req.documentId(), title, type, pageRef, note,
                authenticityAlertFor(type, req.documentId() != null), 0L, now);
    }

    @Transactional
    public void linkFactEvidence(OmegaPrincipal actor, UUID expedienteId, UUID factId, UUID evidenceId, String relationNote) {
        requireLegalWriter(actor, expedienteId);
        String cleanNote = LegalCaseService.requireNoControlChars(
                LegalCaseService.normalizeOptional(relationNote), "relationNote", false);
        if (cleanNote != null && cleanNote.length() > 300) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "relationNote excede 300 caracteres.");
        }
        jdbc.update("""
                INSERT INTO omega_rag.legal_fact_evidence (tenant_id, expediente_id, fact_id, evidence_id, relation_note, created_at)
                VALUES (?, ?, ?, ?, ?, NOW())
                ON CONFLICT (tenant_id, expediente_id, fact_id, evidence_id)
                DO UPDATE SET relation_note = EXCLUDED.relation_note
                """, actor.tenantId(), expedienteId, factId, evidenceId, cleanNote);
    }

    @Transactional
    public void unlinkFactEvidence(OmegaPrincipal actor, UUID expedienteId, UUID factId, UUID evidenceId) {
        requireLegalWriter(actor, expedienteId);
        jdbc.update("""
                DELETE FROM omega_rag.legal_fact_evidence
                 WHERE tenant_id = ? AND expediente_id = ? AND fact_id = ? AND evidence_id = ?
                """, actor.tenantId(), expedienteId, factId, evidenceId);
    }

    public static String authenticityAlertFor(String evidenceType, boolean linkedToIndexedDocument) {
        String base = switch (evidenceType == null ? "OTRO" : evidenceType.toUpperCase(Locale.ROOT)) {
            case "MENSAJE_DIGITAL", "CORREO" ->
                    "Alerta orientativa: conserva el archivo nativo (EML/MSG o exportación original con encabezados) y su hash; una captura aislada suele ser objetada.";
            case "AUDIO_VIDEO" ->
                    "Alerta orientativa: preserva el archivo original sin recompresión ni recortes y documenta el dispositivo de captura.";
            case "DOCUMENTO_PRIVADO" ->
                    "Alerta orientativa: verifica integridad de firmas, anexos completos y custodia del ejemplar original.";
            case "DOCUMENTO_PUBLICO" ->
                    "Alerta orientativa: verifica vigencia, autoridad emisora y código de validación oficial si aplica.";
            case "PERITAJE" ->
                    "Alerta orientativa: confirma idoneidad del perito, anexos técnicos y trazabilidad de las fuentes examinadas.";
            case "TESTIMONIO" ->
                    "Alerta orientativa: contrasta fechas y hechos con soporte documental adicional para reducir contradicciones.";
            default ->
                    "Alerta orientativa: documenta origen, fecha de obtención y custodia local del soporte.";
        };
        return linkedToIndexedDocument ? base : base + " Sin documento indexado vinculado en el expediente.";
    }

    private void requireLegalWriter(OmegaPrincipal actor, UUID expedienteId) {
        if (actor == null || actor.role() == Role.CLIENT) {
            throw new AccessDeniedException("El rol CLIENT solo tiene permiso de lectura sobre la matriz de hechos y pruebas.");
        }
        authorization.requireWriteAccess(actor, expedienteId);
    }

    private static String validateStatement(String raw) {
        String clean = LegalCaseService.requireNoControlChars(
                LegalCaseService.normalizeOptional(raw), "statement", true);
        if (clean == null || clean.length() < 3 || clean.length() > 4000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El hecho debe tener entre 3 y 4000 caracteres.");
        }
        return clean;
    }

    private static String normalizeFactStatus(String raw) {
        String norm = raw == null || raw.isBlank() ? "DRAFT" : raw.strip().toUpperCase(Locale.ROOT);
        if (!ALLOWED_FACT_STATUSES.contains(norm)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Estado de hecho inválido.");
        }
        return norm;
    }

    private static String normalizeEvidenceType(String raw) {
        String norm = raw == null || raw.isBlank() ? "OTRO" : raw.strip().toUpperCase(Locale.ROOT);
        if (!ALLOWED_EVIDENCE_TYPES.contains(norm)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tipo de prueba inválido.");
        }
        return norm;
    }

    public record FactMutationRequest(
            Integer factOrder,
            String statement,
            LocalDate eventDate,
            Boolean disputed,
            String status,
            Long expectedVersion
    ) {}

    public record EvidenceMutationRequest(
            UUID documentId,
            String title,
            String evidenceType,
            String pageRef,
            String authenticityNote
    ) {}

    public record LinkMutationRequest(UUID factId, UUID evidenceId, String relationNote) {}

    public record FactItem(
            UUID id,
            int factOrder,
            String statement,
            LocalDate eventDate,
            boolean disputed,
            String status,
            long version,
            Instant updatedAt
    ) {}

    public record EvidenceItem(
            UUID id,
            UUID documentId,
            String title,
            String evidenceType,
            String pageRef,
            String authenticityNote,
            String authenticityAlert,
            long version,
            Instant updatedAt
    ) {}

    public record LinkItem(UUID factId, UUID evidenceId, String relationNote, Instant createdAt) {}

    public record MatrixGaps(List<UUID> factsWithoutEvidence, List<UUID> evidenceWithoutFacts) {}

    public record MatrixResponse(
            UUID expedienteId,
            List<FactItem> facts,
            List<EvidenceItem> evidence,
            List<LinkItem> links,
            MatrixGaps gaps,
            String disclaimer
    ) {}
}
