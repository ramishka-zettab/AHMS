package com.zettab.ahms.patient;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.patient.duplicate.DuplicateCheckService;
import com.zettab.ahms.patient.duplicate.DuplicateMatch;
import com.zettab.ahms.patient.duplicate.PatientProfile;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registers a patient, in full or quick, online or from an offline upload. Both paths validate with
 * {@link PatientRegistrationValidator} before anything is written, so an invalid request consumes no PID. The PID
 * comes from {@link NumberSequenceService}; every registration is audited with ids and codes only.
 */
@Service
public class PatientRegistrationService {

    /** The document type of the PID in core.number_sequence, and of the temporary number map. */
    public static final String PATIENT_DOC_TYPE = "PATIENT";
    static final String AUDIT_ACTION = "PATIENT_REGISTERED";
    private static final String AUDIT_ENTITY = "patient";
    private static final String PDPA = "PDPA";
    private static final String PHOTO = "PHOTO";
    private static final String RESEARCH = "RESEARCH";

    private final JdbcTemplate jdbc;
    private final NumberSequenceService numbers;
    private final ReferenceDataService refData;
    private final AuditService audit;
    private final DuplicateCheckService duplicates;
    private final Clock clock;

    PatientRegistrationService(JdbcTemplate jdbc, NumberSequenceService numbers, ReferenceDataService refData,
            AuditService audit, DuplicateCheckService duplicates, Clock clock) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.refData = refData;
        this.audit = audit;
        this.duplicates = duplicates;
        this.clock = clock;
    }

    @Transactional
    public PatientRegistrationView register(RegisterPatientRequest request, String userId, String ip) {
        PatientRegistrationView view = registerAt(request, null, userId, null, ip, now(), false);
        duplicates.checkPatient(view.id());
        return view;
    }

    @Transactional
    public PatientRegistrationView registerQuick(QuickRegisterPatientRequest request, String userId, String ip) {
        PatientRegistrationView view = registerAt(null, request, userId, null, ip, now(), false);
        duplicates.checkPatient(view.id());
        return view;
    }

    /**
     * Registers from an offline upload, at the time the change happened on the device. Exactly one of {@code full}
     * and {@code quick} is given. It does not run the duplicate check: {@code PatientDuplicateUploadCheck} does,
     * after the change has committed.
     */
    @Transactional
    public PatientRegistrationView registerOffline(RegisterPatientRequest full, QuickRegisterPatientRequest quick,
            String userId, String deviceId, String ip, Instant eventAt) {
        return registerAt(full, quick, userId, deviceId, ip, eventAt, true);
    }

    /** Likely duplicates of what has been typed so far. Reads only; see {@link DuplicateCheckService#preview}. */
    public List<DuplicateMatch> previewDuplicates(DuplicatePreviewRequest request) {
        LocalDate today = LocalDate.ofInstant(now(), NumberSequenceService.HOSPITAL_ZONE);
        LocalDate dob = request.dateOfBirth();
        if (dob == null && request.ageYears() != null) {
            dob = PatientRegistrationValidator.dateOfBirth(null, request.ageYears(), today);
        }
        // A date no patient can have (a half-typed year) is left out, not sent to the database.
        if (dob != null && (dob.isAfter(today) || dob.isBefore(today.minusYears(
                PatientRegistrationValidator.MAX_AGE_YEARS + 1)))) {
            dob = null;
        }
        return duplicates.preview(new PatientProfile(0, request.firstName(), request.lastName(), dob,
            request.mobile(), request.nic()));
    }

    public Optional<Long> idForPid(String pid) {
        return jdbc.queryForList("SELECT id FROM patient.patient WHERE pid = ?", Long.class, pid).stream()
            .findFirst();
    }

    private PatientRegistrationView registerAt(RegisterPatientRequest full, QuickRegisterPatientRequest quick,
            String userId, String deviceId, String ip, Instant at, boolean offline) {
        if ((full == null) == (quick == null)) {
            throw new IllegalArgumentException("Exactly one of the full and the quick request is needed");
        }
        RegistrationRules rules = loadRules();
        LocalDate today = LocalDate.ofInstant(at, NumberSequenceService.HOSPITAL_ZONE);
        List<FieldIssue> issues = new ArrayList<>(full != null
            ? PatientRegistrationValidator.validate(full, rules, this::isActive, today)
            : PatientRegistrationValidator.validateQuick(quick, rules, this::isActive, today));
        PrivacyNoticeInput notice = full != null ? full.privacyNotice() : quick.privacyNotice();
        if (deviceId != null && notice != null && notice.noticeVersion() == null) {
            // Queued before the relationship was asked for (AHMS-68): refusing it now would lose the registration.
            issues.removeIf(i -> i.field().equals("privacyNotice.guardianRelationshipCode")
                && i.messageKey().endsWith("NotNull"));
        }
        if (notice != null && notice.noticeVersion() != null && !noticeExists(notice.noticeVersion())) {
            issues.add(FieldIssue.of("privacyNotice.noticeVersion", "UnknownCode"));
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }

        String pid = numbers.next(PATIENT_DOC_TYPE);
        OffsetDateTime when = at.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        long id = full != null ? insertFull(full, pid, today, userId, when) : insertQuick(quick, pid, today);
        // An offline entry that names no version saw none that is known here, so none is claimed for it.
        Integer noticeVersion = notice.noticeVersion();
        if (noticeVersion == null && deviceId == null) {
            noticeVersion = noticeInForce(when).version();
        }
        insertConsents(id, notice, noticeVersion, userId, when);
        audit.record(new AuditEvent(userId, deviceId, ip, AUDIT_ACTION, AUDIT_ENTITY, String.valueOf(id), null, null,
            Map.of("pid", pid, "quick", String.valueOf(quick != null), "offline", String.valueOf(offline))));
        return new PatientRegistrationView(id, pid, quick != null);
    }

    private long insertFull(RegisterPatientRequest r, String pid, LocalDate today, String userId,
            OffsetDateTime when) {
        long id = insertPatient(pid, r.titleCode(), r.firstName(), r.lastName(), r.sexCode(),
            PatientRegistrationValidator.dateOfBirth(r.dateOfBirth(), r.ageYears(), today), r.ageYears() != null,
            r.nic(), r.language(), r.patientType(), r.allergyStatus(), r.referredByCode(), false);
        insertContact(id, r.mobile(), r.otherPhone(), r.email(), r.address(), r.cityCode());
        EmergencyContactInput contact = r.emergencyContact();
        jdbc.update("INSERT INTO patient.emergency_contact (patient_id, name, relationship_code, phone) "
            + "VALUES (?, ?, ?, ?)", id, contact.name().strip(), contact.relationshipCode(), contact.phone());
        if (r.allergies() != null) {
            for (AllergyInput a : r.allergies()) {
                jdbc.update("INSERT INTO patient.allergy (patient_id, substance, allergy_type_code, reaction, "
                    + "severity_code, recorded_by, recorded_at) VALUES (?, ?, ?, ?, ?, ?, ?)", id,
                    a.substance().strip(), blankToNull(a.allergyTypeCode()), blankToNull(a.reaction()),
                    blankToNull(a.severityCode()), Long.parseLong(userId), when);
            }
        }
        return id;
    }

    private long insertQuick(QuickRegisterPatientRequest r, String pid, LocalDate today) {
        long id = insertPatient(pid, r.titleCode(), r.firstName(), r.lastName(), r.sexCode(),
            PatientRegistrationValidator.dateOfBirth(r.dateOfBirth(), r.ageYears(), today), r.ageYears() != null,
            null, r.language(), r.patientType(), AllergyStatus.NOT_RECORDED.name(), null, true);
        insertContact(id, r.mobile(), null, null, null, null);
        return id;
    }

    private long insertPatient(String pid, String titleCode, String firstName, String lastName, String sexCode,
            LocalDate dateOfBirth, boolean dobEstimated, String nic, String language, String patientType,
            String allergyStatus, String referredByCode, boolean quick) {
        return jdbc.queryForObject("INSERT INTO patient.patient (pid, title_code, first_name, last_name, sex_code, "
            + "date_of_birth, dob_estimated, nic, preferred_language, patient_type_default, allergy_status, "
            + "referred_by_code, quick_registered) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
            Long.class, pid, blankToNull(titleCode), firstName.strip(), blankToNull(lastName), sexCode, dateOfBirth,
            dobEstimated, blankToNull(nic), language, patientType, allergyStatus, blankToNull(referredByCode), quick);
    }

    private void insertContact(long patientId, String mobile, String otherPhone, String email, String address,
            String cityCode) {
        jdbc.update("INSERT INTO patient.patient_contact (patient_id, mobile, other_phone, email, address, city_code) "
            + "VALUES (?, ?, ?, ?, ?, ?)", patientId, mobile, blankToNull(otherPhone), blankToNull(email),
            blankToNull(address), blankToNull(cityCode));
    }

    /** The privacy notice, and a row each for the separate consents that were given. */
    private void insertConsents(long patientId, PrivacyNoticeInput notice, Integer version, String userId,
            OffsetDateTime when) {
        // A patient who signs for themselves has no relationship to record.
        String relationship = ConsentSigner.PATIENT.name().equals(notice.signedBy())
            ? null : notice.guardianRelationshipCode();
        List<String> types = new ArrayList<>(List.of(PDPA));
        if (Boolean.TRUE.equals(notice.photoConsent())) {
            types.add(PHOTO);
        }
        if (Boolean.TRUE.equals(notice.researchConsent())) {
            types.add(RESEARCH);
        }
        for (String type : types) {
            jdbc.update("INSERT INTO patient.consent (patient_id, consent_type, signed_by, guardian_name, "
                + "guardian_relationship_code, notice_version, recorded_by, signed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                patientId, type, notice.signedBy(), blankToNull(notice.guardianName()), relationship, version,
                Long.parseLong(userId), when);
        }
    }

    private boolean noticeExists(int version) {
        return !jdbc.queryForList("SELECT 1 FROM patient.privacy_notice WHERE version = ?", Integer.class, version)
            .isEmpty();
    }

    /** The newest version there was at that moment, or the first for a time before any. */
    PrivacyNoticeView noticeInForce(OffsetDateTime at) {
        return jdbc.queryForObject("SELECT version, approved_at IS NOT NULL AS approved, text_en, text_si, text_ta "
            + "FROM patient.privacy_notice ORDER BY created_at <= ? DESC, "
            + "CASE WHEN created_at <= ? THEN -version ELSE version END LIMIT 1",
            (rs, i) -> new PrivacyNoticeView(rs.getInt("version"), rs.getBoolean("approved"),
                new PrivacyNoticeView.Text(rs.getString("text_en"), rs.getString("text_si"),
                    rs.getString("text_ta"))),
            at, at);
    }

    /** The notice to show at a registration made now. */
    public PrivacyNoticeView currentNotice() {
        return noticeInForce(now().atOffset(ZoneOffset.UTC));
    }

    RegistrationRules loadRules() {
        Map<String, Integer> values = new HashMap<>();
        jdbc.query("SELECT rule_key, value FROM patient.registration_rule",
            rs -> {
                values.put(rs.getString("rule_key"), rs.getInt("value"));
            });
        return RegistrationRules.from(values);
    }

    private boolean isActive(String listKey, String code) {
        return refData.find(listKey)
            .map(list -> list.items().stream().anyMatch(i -> i.active() && i.code().equals(code)))
            .orElse(false);
    }

    private Instant now() {
        return Instant.now(clock);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
