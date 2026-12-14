package com.omega.platform.service;

import com.omega.platform.ingest.InvalidDocumentException;
import com.omega.platform.ingest.PdfSecuritySanitizer;
import com.omega.platform.ingest.UnsafeDocumentException;
import com.omega.platform.integration.forensic.ArchiveSecurityValidator;
import com.omega.platform.security.OmegaPrincipal;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Seguridad del Despacho (L2 · propuesta Q12 aprobada).
 * Inspección estructural efímera 100% Zero-Retention en RAM / archivo temporal purgado en finally:
 * nunca crea filas en documents ni document_chunks, nunca envía contenido a IA externa
 * y nunca registra el nombre del archivo ni URLs en auditoría.
 */
@Service
public class LegalDeskSecurityService {

    public static final long MAX_INSPECT_BYTES = 25L * 1024L * 1024L; // 25 MiB
    private static final int MAX_XML_ENTRY_BYTES = 4 * 1024 * 1024;

    public static final String VERDICT_CLEAN = "CLEAN_RULES";
    public static final String VERDICT_SUSPICIOUS = "SUSPICIOUS";
    public static final String VERDICT_BLOCKED = "BLOCKED";

    private static final String HONEST_CLEAN =
            "Sin señales detectadas con las reglas actuales; no garantiza ausencia de amenazas desconocidas.";
    private static final String HONEST_SUSPICIOUS =
            "Se detectaron señales estructurales que requieren revisión antes de abrir o reenviar el archivo.";
    private static final String HONEST_BLOCKED =
            "Archivo bloqueado por contener elementos activos, firma ejecutable o estructuras de alto riesgo.";

    private final PdfSecuritySanitizer pdfSanitizer;
    private final ArchiveSecurityValidator archiveValidator;
    private final LegalQuotaService quotaService;
    private final AuditLogService auditLogService;
    private final boolean moduleEnabled;

    public LegalDeskSecurityService(
            PdfSecuritySanitizer pdfSanitizer,
            ArchiveSecurityValidator archiveValidator,
            LegalQuotaService quotaService,
            AuditLogService auditLogService,
            @Value("${omega.legal.seguridad-despacho.enabled:true}") boolean moduleEnabled
    ) {
        this.pdfSanitizer = pdfSanitizer;
        this.archiveValidator = archiveValidator;
        this.quotaService = quotaService;
        this.auditLogService = auditLogService;
        this.moduleEnabled = moduleEnabled;
    }

    public DeskFileInspectionResult inspectFile(OmegaPrincipal actor, MultipartFile file) {
        if (!moduleEnabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "El módulo Seguridad del Despacho no está habilitado.");
        }
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Adjunta un archivo válido para inspeccionar.");
        }
        if (file.getSize() > MAX_INSPECT_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "El archivo supera el límite de 25 MiB.");
        }
        if (quotaService != null) {
            quotaService.checkDeskSecurityRate(actor);
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No se pudieron leer los bytes del archivo.");
        }
        if (bytes.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El archivo está vacío.");
        }
        if (bytes.length > MAX_INSPECT_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "El archivo supera el límite de 25 MiB.");
        }

        String sha256 = sha256Hex(bytes);
        String declaredExt = extractExtension(file.getOriginalFilename());
        String detectedFormat = detectMagicFormat(bytes);
        List<String> signals = new ArrayList<>();
        String verdict = VERDICT_CLEAN;

        Path ephemeralFile = null;
        try {
            if ("EXECUTABLE".equals(detectedFormat)) {
                verdict = VERDICT_BLOCKED;
                signals.add("La firma binaria corresponde a un archivo ejecutable (PE/ELF/Mach-O).");
            } else if ("PDF".equals(detectedFormat)) {
                ephemeralFile = Files.createTempFile("omega-desk-sec-", ".pdf");
                Files.write(ephemeralFile, bytes);
                try {
                    pdfSanitizer.validateCleanPdf(ephemeralFile);
                } catch (UnsafeDocumentException ex) {
                    verdict = VERDICT_BLOCKED;
                    signals.add(ex.getMessage());
                } catch (InvalidDocumentException ex) {
                    verdict = VERDICT_SUSPICIOUS;
                    signals.add(ex.getMessage());
                }
            } else if ("ZIP_CONTAINER".equals(detectedFormat)) {
                ZipInspection zipRes = inspectZipOrOfficeContainer(bytes);
                detectedFormat = zipRes.resolvedFormat();
                verdict = zipRes.verdict();
                signals.addAll(zipRes.signals());
            } else if ("OLE_OFFICE_LEGACY".equals(detectedFormat)) {
                verdict = VERDICT_SUSPICIOUS;
                signals.add("Formato Office heredado (.doc/.xls/.ppt OLE2) con soporte histórico de macros; conviértelo a PDF o DOCX verificado antes de abrirlo.");
            } else if ("PNG".equals(detectedFormat) || "JPEG".equals(detectedFormat)) {
                if (!isValidImage(bytes)) {
                    verdict = VERDICT_SUSPICIOUS;
                    signals.add("La imagen presenta una estructura anómala o incompleta.");
                }
            } else {
                verdict = VERDICT_SUSPICIOUS;
                signals.add("Formato binario no reconocido dentro de los tipos documentales habituales (PDF, DOCX/XLSX/PPTX, PNG, JPEG).");
            }

            if (hasExtensionMismatch(declaredExt, detectedFormat)) {
                signals.add("La extensión declarada (." + declaredExt + ") no coincide con la firma binaria real (" + detectedFormat + ").");
                if (VERDICT_CLEAN.equals(verdict)) {
                    verdict = VERDICT_SUSPICIOUS;
                }
            }
        } catch (IOException ex) {
            verdict = VERDICT_SUSPICIOUS;
            signals.add("No se pudo completar la inspección estructural del archivo.");
        } finally {
            if (ephemeralFile != null) {
                try {
                    Files.deleteIfExists(ephemeralFile);
                } catch (IOException ignored) {
                    // Best-effort cleanup de archivo efímero
                }
            }
        }

        String summary = switch (verdict) {
            case VERDICT_BLOCKED -> HONEST_BLOCKED;
            case VERDICT_SUSPICIOUS -> HONEST_SUSPICIOUS;
            default -> HONEST_CLEAN;
        };

        if (auditLogService != null && actor != null) {
            auditLogService.record(
                    actor.tenantId(),
                    actor.userId(),
                    "DESK_SECURITY_CHECK_EXECUTED",
                    "DESK_SECURITY",
                    sha256.substring(0, 16),
                    Map.of(
                            "checkType", "FILE",
                            "detectedFormat", detectedFormat,
                            "verdict", verdict,
                            "sha256", sha256,
                            "signalCount", signals.size()
                    )
            );
        }

        return new DeskFileInspectionResult(
                detectedFormat,
                sha256,
                bytes.length,
                verdict,
                summary,
                List.copyOf(signals),
                true,
                Instant.now()
        );
    }

    private ZipInspection inspectZipOrOfficeContainer(byte[] bytes) {
        List<String> signals = new ArrayList<>();
        String verdict = VERDICT_CLEAN;
        String resolvedFormat = "ZIP";
        try {
            archiveValidator.validateArchiveBytes("upload.zip", bytes);
        } catch (RuntimeException ex) {
            return new ZipInspection("ZIP", VERDICT_BLOCKED, List.of("Contenedor comprimido bloqueado por validación de seguridad: " + ex.getMessage()));
        }

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (name.equals("word/document.xml")) resolvedFormat = "DOCX";
                else if (name.equals("xl/workbook.xml")) resolvedFormat = "XLSX";
                else if (name.equals("ppt/presentation.xml")) resolvedFormat = "PPTX";

                if (name.contains("vbaproject") || name.endsWith(".bin") && name.contains("vba")
                        || name.contains("/activex/") || name.contains("/embeddings/")) {
                    verdict = VERDICT_BLOCKED;
                    signals.add("El documento Office contiene macros VBA, controles ActiveX u objetos embebidos activos.");
                }

                if (name.endsWith(".rels") || name.endsWith(".xml")) {
                    byte[] xmlBytes = zis.readNBytes(MAX_XML_ENTRY_BYTES + 1);
                    if (xmlBytes.length > MAX_XML_ENTRY_BYTES) {
                        verdict = VERDICT_BLOCKED;
                        signals.add("Una estructura XML interna supera el límite defensivo de tamaño.");
                        break;
                    }
                    String xmlSample = new String(xmlBytes, 0, Math.min(xmlBytes.length, 4096), StandardCharsets.UTF_8);
                    if (xmlSample.contains("<!DOCTYPE") || xmlSample.contains("<!ENTITY")) {
                        verdict = VERDICT_BLOCKED;
                        signals.add("Declaración DOCTYPE/ENTITY detectada en XML interno (riesgo XXE).");
                    } else if (name.endsWith(".rels")) {
                        try {
                            Document doc = parseXmlHardened(xmlBytes);
                            var rels = doc.getElementsByTagNameNS("*", "Relationship");
                            for (int i = 0; i < rels.getLength(); i++) {
                                Element el = (Element) rels.item(i);
                                if ("External".equalsIgnoreCase(el.getAttribute("TargetMode"))) {
                                    if (!VERDICT_BLOCKED.equals(verdict)) {
                                        verdict = VERDICT_SUSPICIOUS;
                                    }
                                    signals.add("El archivo Office contiene relaciones o plantillas apuntando a un destino externo.");
                                    break;
                                }
                            }
                        } catch (Exception ex) {
                            verdict = VERDICT_BLOCKED;
                            signals.add("Relación XML malformada o bloqueada por parser endurecido.");
                        }
                    }
                }
            }
        } catch (IOException ex) {
            return new ZipInspection(resolvedFormat, VERDICT_SUSPICIOUS, List.of("No se pudo recorrer la estructura ZIP del archivo."));
        }
        return new ZipInspection(resolvedFormat, verdict, signals);
    }

    private static Document parseXmlHardened(byte[] xmlBytes) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        return dbf.newDocumentBuilder().parse(new ByteArrayInputStream(xmlBytes));
    }

    private static boolean isValidImage(byte[] bytes) {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return false;
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                return reader.getWidth(0) > 0 && reader.getHeight(0) > 0;
            } finally {
                reader.dispose();
            }
        } catch (Exception ex) {
            return false;
        }
    }

    static String detectMagicFormat(byte[] b) {
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') {
            return "PDF";
        }
        if (b.length >= 4 && b[0] == 'P' && b[1] == 'K' && (b[2] == 0x03 || b[2] == 0x05 || b[2] == 0x07)) {
            return "ZIP_CONTAINER";
        }
        if (b.length >= 8
                && (b[0] & 0xFF) == 0xD0 && (b[1] & 0xFF) == 0xCF && (b[2] & 0xFF) == 0x11 && (b[3] & 0xFF) == 0xE0) {
            return "OLE_OFFICE_LEGACY";
        }
        if (b.length >= 8
                && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "PNG";
        }
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "JPEG";
        }
        if ((b.length >= 2 && b[0] == 'M' && b[1] == 'Z')
                || (b.length >= 4 && (b[0] & 0xFF) == 0x7F && b[1] == 'E' && b[2] == 'L' && b[3] == 'F')
                || (b.length >= 4 && (b[0] & 0xFF) == 0xCA && (b[1] & 0xFF) == 0xFE && (b[2] & 0xFF) == 0xBA && (b[3] & 0xFF) == 0xBE)) {
            return "EXECUTABLE";
        }
        return "UNKNOWN";
    }

    private static String extractExtension(String filename) {
        if (filename == null || !filename.contains(".")) return "";
        String ext = filename.substring(filename.lastIndexOf('.') + 1).trim().toLowerCase(Locale.ROOT);
        return ext.replaceAll("[^a-z0-9]", "");
    }

    private static boolean hasExtensionMismatch(String ext, String detectedFormat) {
        if (ext.isEmpty()) return false;
        return switch (ext) {
            case "pdf" -> !"PDF".equals(detectedFormat);
            case "docx" -> !"DOCX".equals(detectedFormat);
            case "xlsx" -> !"XLSX".equals(detectedFormat);
            case "pptx" -> !"PPTX".equals(detectedFormat);
            case "png" -> !"PNG".equals(detectedFormat);
            case "jpg", "jpeg" -> !"JPEG".equals(detectedFormat);
            case "zip" -> !Set.of("ZIP", "DOCX", "XLSX", "PPTX").contains(detectedFormat);
            default -> false;
        };
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }

    private record ZipInspection(String resolvedFormat, String verdict, List<String> signals) {}

    public record DeskFileInspectionResult(
            String detectedFormat,
            String sha256Hash,
            long sizeBytes,
            String verdict,
            String summary,
            List<String> signals,
            boolean zeroRetentionPurged,
            Instant inspectedAt
    ) {}
}
