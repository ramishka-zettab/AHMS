package com.zettab.ahms.patient.document;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.identity.UserNameService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import com.zettab.ahms.storage.ObjectStorage;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Patient documents: the file goes to private storage, its row and the audit entry to the database. Scope is checked
 * by the controller before any of these is called. Audit rows carry ids, types and sizes, never names, keys or links.
 */
@Service
public class PatientDocumentService {

    private static final Logger LOG = LoggerFactory.getLogger(PatientDocumentService.class);
    private static final String ENTITY = "patient";
    private static final String KEY_PREFIX = "patient-documents/";
    private static final int BYTES_PER_MB = 1024 * 1024;
    /** The width of patient_document.name. */
    private static final int NAME_MAX = 255;
    private static final String NO_NAME = "document";
    /** Control characters and the marks that reorder text, which can disguise a file name. */
    private static final Pattern HIDDEN = Pattern.compile("[\\p{Cc}\\u061C\\u200E\\u200F\\u202A-\\u202E"
        + "\\u2066-\\u2069]");
    private static final String SELECT = "SELECT id, name, content_type, size_bytes, uploaded_at, uploaded_by "
        + "FROM patient.patient_document";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectStorage storage;
    private final AuditService audit;
    private final SettingsService settings;
    private final UserNameService users;

    PatientDocumentService(JdbcTemplate jdbc, TransactionTemplate tx, ObjectStorage storage, AuditService audit,
            SettingsService settings, UserNameService users) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.storage = storage;
        this.audit = audit;
        this.settings = settings;
        this.users = users;
    }

    PatientDocumentList list(long patientId, PageQuery page, String userId, String ip) {
        requirePatient(patientId);
        int maxSizeMb = maxSizeMb();
        PageResult<PatientDocumentView> documents = tx.execute(status -> {
            Long total = jdbc.queryForObject("SELECT count(*) FROM patient.patient_document WHERE patient_id = ?",
                Long.class, patientId);
            List<Row> rows = jdbc.query(SELECT + " WHERE patient_id = ? ORDER BY uploaded_at DESC, id DESC "
                + "LIMIT ? OFFSET ?", PatientDocumentService::row, patientId, page.size(),
                (long) page.page() * page.size());
            audit.record(new AuditEvent(userId, null, ip, "PATIENT_RECORD_VIEWED", ENTITY, String.valueOf(patientId),
                null, null, Map.of("view", "documents")));
            return PageResult.of(views(rows), page, total == null ? 0 : total);
        });
        return new PatientDocumentList(documents, maxSizeMb);
    }

    /**
     * The file is stored first and outside any transaction, so no database lock waits on the network. A failed insert
     * leaves an object nothing refers to; it is not deleted, because after a lost commit answer the row may exist.
     */
    PatientDocumentView upload(long patientId, String fileName, byte[] file, String userId, String ip) {
        requirePatient(patientId);
        if (file.length == 0) {
            throw refused("NotEmpty");
        }
        if (file.length > (long) maxSizeMb() * BYTES_PER_MB) {
            throw refused("DocumentTooLarge");
        }
        DocumentType type = DocumentType.of(file).orElseThrow(() -> refused("DocumentType"));
        String name = cleanName(fileName);
        String key = KEY_PREFIX + UUID.randomUUID();
        storage.put(key, file, type.contentType());
        try {
            return tx.execute(status -> {
                Row row = jdbc.queryForObject("INSERT INTO patient.patient_document (patient_id, storage_key, name, "
                    + "content_type, size_bytes, uploaded_by) VALUES (?, ?, ?, ?, ?, ?) "
                    + "RETURNING id, name, content_type, size_bytes, uploaded_at, uploaded_by",
                    PatientDocumentService::row, patientId, key, name, type.contentType(), file.length,
                    Long.valueOf(userId));
                audit.record(new AuditEvent(userId, null, ip, "PATIENT_DOCUMENT_UPLOADED", ENTITY,
                    String.valueOf(patientId), null, sha256(file), Map.of("documentId", String.valueOf(row.id()),
                        "contentType", type.contentType(), "sizeBytes", String.valueOf(file.length))));
                return views(List.of(row)).getFirst();
            });
        } catch (RuntimeException e) {
            LOG.warn("A stored document was not recorded; object {} is left in storage", key);
            throw e;
        }
    }

    /** Access is audited here: the download itself goes straight to storage and may be repeated until expiry. */
    DocumentLink link(long patientId, long documentId, String userId, String ip) {
        int minutes = required(SettingKeys.SECURITY_DOCUMENT_LINK_VALIDITY);
        return tx.execute(status -> {
            var found = jdbc.queryForList("SELECT storage_key, content_type FROM patient.patient_document "
                + "WHERE id = ? AND patient_id = ?", documentId, patientId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            DocumentType type = DocumentType.ofContentType((String) found.get("content_type"));
            var link = storage.presignGet((String) found.get("storage_key"),
                "document-" + documentId + "." + type.extension(), Duration.ofMinutes(minutes));
            audit.record(new AuditEvent(userId, null, ip, "PATIENT_DOCUMENT_LINK_ISSUED", ENTITY,
                String.valueOf(patientId), null, null, Map.of("documentId", String.valueOf(documentId),
                    "validMinutes", String.valueOf(minutes))));
            return new DocumentLink(link.url().toString(), link.expiresAt());
        });
    }

    /** The name is shown as typed, but without a folder path or characters that hide what it says. */
    static String cleanName(String fileName) {
        if (fileName == null) {
            return NO_NAME;
        }
        String last = fileName.substring(Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\')) + 1);
        String name = HIDDEN.matcher(last).replaceAll("").strip();
        if (name.codePointCount(0, name.length()) > NAME_MAX) {
            name = name.substring(0, name.offsetByCodePoints(0, NAME_MAX));
        }
        return name.isEmpty() ? NO_NAME : name;
    }

    private record Row(long id, String name, String contentType, long sizeBytes, Timestamp uploadedAt,
        long uploadedBy) {
    }

    private static Row row(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getLong("id"), rs.getString("name"), rs.getString("content_type"),
            rs.getLong("size_bytes"), rs.getTimestamp("uploaded_at"), rs.getLong("uploaded_by"));
    }

    private List<PatientDocumentView> views(List<Row> rows) {
        Map<Long, String> names = users.names(rows.stream().map(Row::uploadedBy).distinct().toList());
        return rows.stream().map(r -> new PatientDocumentView(r.id(), r.name(), r.contentType(), r.sizeBytes(),
            r.uploadedAt().toInstant(), names.get(r.uploadedBy()))).toList();
    }

    private void requirePatient(long patientId) {
        Boolean found = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM patient.patient WHERE id = ?)",
            Boolean.class, patientId);
        if (!Boolean.TRUE.equals(found)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private int maxSizeMb() {
        return required(SettingKeys.LIMITS_DOCUMENT_MAX_SIZE);
    }

    /** Both settings are seeded with a value; a blank one must not mean "no limit". */
    private int required(String key) {
        return settings.integer(key).orElseThrow(() -> new IllegalStateException("Setting not set: " + key));
    }

    private static InvalidInputException refused(String code) {
        return new InvalidInputException(List.of(FieldIssue.of("file", code)));
    }

    private static String sha256(byte[] file) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
