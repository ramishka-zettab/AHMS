package com.zettab.ahms.prescription;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.patient.document.DocumentLink;
import com.zettab.ahms.patient.document.DocumentType;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.storage.ObjectStorage;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * The photo of the paper a prescription was typed from. Saving a prescription never waits for it. The same file rules,
 * size limit and link validity as for patient documents apply. Audit rows carry ids, types and sizes only.
 */
@Service
public class PrescriptionPhotoService {

    private static final Logger LOG = LoggerFactory.getLogger(PrescriptionPhotoService.class);
    private static final String ENTITY = "prescription";
    private static final String KEY_PREFIX = "prescription-photos/";
    private static final int BYTES_PER_MB = 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectStorage storage;
    private final AuditService audit;
    private final SettingsService settings;

    PrescriptionPhotoService(JdbcTemplate jdbc, TransactionTemplate tx, ObjectStorage storage, AuditService audit,
            SettingsService settings) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.storage = storage;
        this.audit = audit;
        this.settings = settings;
    }

    /**
     * The file is stored first and outside any transaction, so no database lock waits on the network. A failed insert
     * leaves an object nothing refers to.
     */
    void add(long prescriptionId, byte[] file, String userId, String ip) {
        String status = jdbc.queryForList("SELECT status FROM clinical.prescription WHERE id = ?", String.class,
            prescriptionId).stream().findFirst().orElseThrow(PrescriptionNotFoundException::new);
        if (status.equals("ENTERED_IN_ERROR")) {
            throw new PrescriptionConflictException("This prescription was entered in error");
        }
        if (file.length == 0) {
            throw refused("NotEmpty");
        }
        if (file.length > (long) required(SettingKeys.LIMITS_DOCUMENT_MAX_SIZE) * BYTES_PER_MB) {
            throw refused("DocumentTooLarge");
        }
        DocumentType type = DocumentType.of(file).orElseThrow(() -> refused("DocumentType"));
        String key = KEY_PREFIX + UUID.randomUUID();
        storage.put(key, file, type.contentType());
        try {
            tx.executeWithoutResult(done -> {
                jdbc.update("INSERT INTO clinical.prescription_photo (prescription_id, storage_key, content_type, "
                    + "size_bytes, uploaded_by) VALUES (?, ?, ?, ?, ?)", prescriptionId, key, type.contentType(),
                    file.length, Long.valueOf(userId));
                audit.record(new AuditEvent(userId, null, ip, "PRESCRIPTION_PHOTO_UPLOADED", ENTITY,
                    String.valueOf(prescriptionId), null, sha256(file), Map.of("contentType", type.contentType(),
                        "sizeBytes", String.valueOf(file.length))));
            });
        } catch (RuntimeException e) {
            LOG.warn("A stored photo was not recorded; object {} is left in storage", key);
            throw e;
        }
    }

    /** A link to the newest photo. Access is audited here: the download itself goes straight to storage. */
    DocumentLink link(long prescriptionId, String userId, String ip) {
        int minutes = required(SettingKeys.SECURITY_DOCUMENT_LINK_VALIDITY);
        return tx.execute(status -> {
            var found = jdbc.queryForList("SELECT storage_key, content_type FROM clinical.prescription_photo "
                + "WHERE prescription_id = ? ORDER BY id DESC LIMIT 1", prescriptionId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            DocumentType type = DocumentType.ofContentType((String) found.get("content_type"));
            var link = storage.presignGet((String) found.get("storage_key"),
                "prescription-" + prescriptionId + "." + type.extension(), Duration.ofMinutes(minutes));
            audit.record(new AuditEvent(userId, null, ip, "PRESCRIPTION_PHOTO_LINK_ISSUED", ENTITY,
                String.valueOf(prescriptionId), null, null, Map.of("validMinutes", String.valueOf(minutes))));
            return new DocumentLink(link.url().toString(), link.expiresAt());
        });
    }

    /** In the audit chain, so that a file swapped in storage can be told from the one uploaded. */
    private static String sha256(byte[] file) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private int required(String key) {
        return settings.integer(key).orElseThrow(() -> new IllegalStateException("Setting not set: " + key));
    }

    private static InvalidInputException refused(String code) {
        return new InvalidInputException(List.of(FieldIssue.of("file", code)));
    }
}
