package com.omega.platform.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.omega.platform.ingest.PdfSecuritySanitizer;
import com.omega.platform.integration.forensic.ArchiveSecurityValidator;
import com.omega.platform.security.OmegaPrincipal;
import com.omega.platform.security.Role;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

class LegalDeskSecurityTest {

    private final OmegaPrincipal actor =
            new OmegaPrincipal(UUID.randomUUID(), UUID.randomUUID(), "abogado@firma.test", Role.ANALYST, true);

    @Test
    @SuppressWarnings("unchecked")
    void cleanPdfPassesWithHonestWordingAndZeroFilenameInAudit() throws Exception {
        byte[] pdfBytes;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            pdfBytes = out.toByteArray();
        }
        AuditLogService audit = mock(AuditLogService.class);
        LegalDeskSecurityService service = new LegalDeskSecurityService(
                new PdfSecuritySanitizer(), new ArchiveSecurityValidator(), null, audit, true);

        var file = new MockMultipartFile("file", "demanda_confidencial_acme.pdf", "application/pdf", pdfBytes);
        var result = service.inspectFile(actor, file);

        assertThat(result.detectedFormat()).isEqualTo("PDF");
        assertThat(result.verdict()).isEqualTo(LegalDeskSecurityService.VERDICT_CLEAN);
        assertThat(result.zeroRetentionPurged()).isTrue();
        assertThat(result.summary()).contains("Sin señales detectadas con las reglas actuales");
        assertThat(result.summary().toLowerCase()).doesNotContain("seguro");

        ArgumentCaptor<Map<String, Object>> metaCaptor = ArgumentCaptor.forClass(Map.class);
        verify(audit).record(eq(actor.tenantId()), eq(actor.userId()),
                eq("DESK_SECURITY_CHECK_EXECUTED"), eq("DESK_SECURITY"), eq(result.sha256Hash().substring(0, 16)),
                metaCaptor.capture());
        assertThat(metaCaptor.getValue().toString())
                .doesNotContain("demanda_confidencial_acme.pdf")
                .contains("CLEAN_RULES")
                .contains("PDF");
    }

    @Test
    void blocksExecutableDisguisedAsPdfAndOfficeMacrosAndXxe() throws Exception {
        LegalDeskSecurityService service = new LegalDeskSecurityService(
                new PdfSecuritySanitizer(), new ArchiveSecurityValidator(), null, mock(AuditLogService.class), true);

        var fakePdf = new MockMultipartFile("file", "notificacion_juzgado.pdf", "application/pdf",
                new byte[] {'M', 'Z', 0x50, 0x00, 0x02, 0x00});
        var exeRes = service.inspectFile(actor, fakePdf);
        assertThat(exeRes.detectedFormat()).isEqualTo("EXECUTABLE");
        assertThat(exeRes.verdict()).isEqualTo(LegalDeskSecurityService.VERDICT_BLOCKED);

        byte[] macroDocx = zipOf(Map.of(
                "word/document.xml", "<w:document/>",
                "word/vbaProject.bin", "macro-payload"
        ));
        var macroRes = service.inspectFile(actor, new MockMultipartFile("file", "contrato.docx", "application/octet-stream", macroDocx));
        assertThat(macroRes.detectedFormat()).isEqualTo("DOCX");
        assertThat(macroRes.verdict()).isEqualTo(LegalDeskSecurityService.VERDICT_BLOCKED);

        byte[] xxeDocx = zipOf(Map.of(
                "word/document.xml", "<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><w:document/>"
        ));
        var xxeRes = service.inspectFile(actor, new MockMultipartFile("file", "xxe.docx", "application/octet-stream", xxeDocx));
        assertThat(xxeRes.verdict()).isEqualTo(LegalDeskSecurityService.VERDICT_BLOCKED);
    }

    @Test
    void disabledFeatureFlagReturns404() {
        LegalDeskSecurityService disabled = new LegalDeskSecurityService(
                new PdfSecuritySanitizer(), new ArchiveSecurityValidator(), null, null, false);
        var file = new MockMultipartFile("file", "a.pdf", "application/pdf", "%PDF-1.4\n".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> disabled.inspectFile(actor, file))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404");
    }

    private static byte[] zipOf(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            for (var e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
