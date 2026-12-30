package com.zettab.ahms.patient;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Patient search, profile, detail edits and the two allergy actions. Scope is checked by the controller before any of
 * these is called. Audit rows carry ids, field names and hashes, never values.
 */
@Service
public class PatientRecordService {

    /** Phone and NIC are only searched once this many digits are typed (AHMS-60). */
    private static final int MIN_SEARCH_DIGITS = 3;
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final String ENTITY = "patient";
    /** The width of the code columns. */
    private static final int CODE_MAX = 49;

    private final JdbcTemplate jdbc;
    private final ReferenceDataService refData;
    private final AuditService audit;
    private final Clock clock;

    PatientRecordService(JdbcTemplate jdbc, ReferenceDataService refData, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.refData = refData;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResult<PatientSummary> search(PatientSearchRequest request, PageQuery page) {
        List<String> where = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        String q = request.q() == null ? "" : request.q().strip();
        if (!q.isEmpty()) {
            String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            List<String> any = new ArrayList<>(List.of(
                "concat_ws(' ', p.first_name, p.last_name) ILIKE ?", "p.pid ILIKE ?"));
            args.add(like);
            args.add(like);
            long digits = q.chars().filter(Character::isDigit).count();
            if (digits >= MIN_SEARCH_DIGITS) {
                any.add("p.nic ILIKE ?");
                args.add(like);
                if (DIGITS.matcher(q).matches()) {
                    any.add("c.mobile LIKE ?");
                    any.add("c.other_phone LIKE ?");
                    args.add(like);
                    args.add(like);
                }
            }
            where.add("(" + String.join(" OR ", any) + ")");
        }
        if (request.patientType() != null) {
            where.add("p.patient_type_default = ?");
            args.add(request.patientType());
        }
        if (request.status() != null) {
            where.add("p.status = ?");
            args.add(request.status());
        }
        // Only the fixed fragments above are joined into the text; every value is a bound parameter.
        String from = " FROM patient.patient p LEFT JOIN patient.patient_contact c ON c.patient_id = p.id"
            + (where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where));
        Long total = jdbc.queryForObject("SELECT count(*)" + from, Long.class, args.toArray());
        args.add(page.size());
        args.add((long) page.page() * page.size());
        LocalDate today = today();
        List<PatientSummary> items = jdbc.query("SELECT p.id, p.pid, "
            + "concat_ws(' ', p.first_name, p.last_name) AS name, p.sex_code, p.date_of_birth, c.mobile, "
            + "p.patient_type_default, p.status" + from + " ORDER BY p.id DESC LIMIT ? OFFSET ?",
            (rs, i) -> new PatientSummary(rs.getLong("id"), rs.getString("pid"), rs.getString("name"),
                rs.getString("sex_code"), age(rs, today), rs.getString("mobile"),
                rs.getString("patient_type_default"), rs.getString("status")), args.toArray());
        return PageResult.of(items, page, total == null ? 0 : total);
    }

    /** Numbers and names by patient id, for screens that list patients such as the queue board. */
    @Transactional(readOnly = true)
    public Map<Long, PatientName> names(List<Long> ids) {
        Map<Long, PatientName> names = new HashMap<>();
        if (ids.isEmpty()) {
            return names;
        }
        String marks = String.join(", ", ids.stream().map(id -> "?").toList());
        jdbc.query("SELECT id, pid, concat_ws(' ', first_name, last_name) AS name FROM patient.patient "
            + "WHERE id IN (" + marks + ")", rs -> {
                names.put(rs.getLong("id"), new PatientName(rs.getString("pid"), rs.getString("name")));
            }, ids.toArray());
        return names;
    }

    /**
     * What a queue of patients shows about each one, by patient id: who they are and their active allergies. The
     * caller checks that the user may see patient records.
     */
    @Transactional(readOnly = true)
    public Map<Long, PatientBrief> briefs(List<Long> ids) {
        Map<Long, PatientBrief> briefs = new HashMap<>();
        if (ids.isEmpty()) {
            return briefs;
        }
        String marks = String.join(", ", ids.stream().map(id -> "?").toList());
        Map<Long, List<AllergyInput>> allergies = new HashMap<>();
        jdbc.query("SELECT patient_id, substance, allergy_type_code, severity_code, reaction FROM patient.allergy "
            + "WHERE state = 'ACTIVE' AND patient_id IN (" + marks + ") ORDER BY id", rs -> {
                allergies.computeIfAbsent(rs.getLong("patient_id"), id -> new ArrayList<>()).add(new AllergyInput(
                    rs.getString("substance"), rs.getString("allergy_type_code"), rs.getString("severity_code"),
                    rs.getString("reaction")));
            }, ids.toArray());
        LocalDate today = today();
        jdbc.query("SELECT id, pid, concat_ws(' ', first_name, last_name) AS name, sex_code, date_of_birth, "
            + "patient_type_default, allergy_status FROM patient.patient WHERE id IN (" + marks + ")", rs -> {
                long id = rs.getLong("id");
                briefs.put(id, new PatientBrief(rs.getString("pid"), rs.getString("name"), rs.getString("sex_code"),
                    age(rs, today), rs.getString("patient_type_default"), rs.getString("allergy_status"),
                    allergies.getOrDefault(id, List.of())));
            }, ids.toArray());
        return briefs;
    }

    /** The usual type of each patient, {@code PAYING} or {@code NON_PAYING}, active or not. */
    @Transactional(readOnly = true)
    public Map<Long, String> defaultTypes(List<Long> ids) {
        Map<Long, String> types = new HashMap<>();
        if (ids.isEmpty()) {
            return types;
        }
        String marks = String.join(", ", ids.stream().map(id -> "?").toList());
        jdbc.query("SELECT id, patient_type_default FROM patient.patient WHERE id IN (" + marks + ")",
            rs -> {
                types.put(rs.getLong("id"), rs.getString("patient_type_default"));
            }, ids.toArray());
        return types;
    }

    /** The record id behind a patient number, for callers that only know the PID (an uploaded offline change). */
    public Optional<Long> idOfPid(String pid) {
        return jdbc.queryForList("SELECT id FROM patient.patient WHERE pid = ?", Long.class, pid).stream()
            .findFirst();
    }

    /**
     * For a module that opens a visit: the patient's default type, {@code PAYING} or {@code NON_PAYING}. Empty when
     * no active patient has the id.
     */
    @Transactional(readOnly = true)
    public Optional<String> activeDefaultType(long id) {
        return jdbc.queryForList("SELECT patient_type_default FROM patient.patient WHERE id = ? AND status = 'ACTIVE'",
            String.class, id).stream().findFirst();
    }

    /**
     * A person opened the profile. Kept out of {@link #get}'s transaction: the audit chain must read the latest row
     * after taking its lock, which a repeatable-read snapshot taken before the lock would not show.
     */
    @Transactional
    public void recordView(PatientDetails profile, String userId, String ip) {
        audit.record(new AuditEvent(userId, null, ip, "PATIENT_RECORD_VIEWED", ENTITY, String.valueOf(profile.id()),
            null, null, Map.of("view", "profile", "pid", profile.pid())));
    }

    /** One snapshot, so the version returned always belongs to the contact and allergies returned with it. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PatientDetails get(long id) {
        LocalDate today = today();
        List<AllergyInput> allergies = jdbc.query("SELECT substance, allergy_type_code, severity_code, reaction "
            + "FROM patient.allergy WHERE patient_id = ? AND state = 'ACTIVE' ORDER BY id",
            (rs, i) -> new AllergyInput(rs.getString("substance"), rs.getString("allergy_type_code"),
                rs.getString("severity_code"), rs.getString("reaction")), id);
        EmergencyContactInput emergency = jdbc.query("SELECT name, relationship_code, phone "
            + "FROM patient.emergency_contact WHERE patient_id = ? ORDER BY id LIMIT 1",
            (rs, i) -> new EmergencyContactInput(rs.getString("name"), rs.getString("relationship_code"),
                rs.getString("phone")), id).stream().findFirst().orElse(null);
        return jdbc.query("SELECT p.*, c.mobile, c.email, c.address, c.city_code, EXISTS (SELECT 1 "
            + "FROM patient.consent s WHERE s.patient_id = p.id AND s.consent_type = 'PDPA') AS pdpa "
            + "FROM patient.patient p LEFT JOIN patient.patient_contact c ON c.patient_id = p.id WHERE p.id = ?",
            (rs, i) -> new PatientDetails(rs.getLong("id"), rs.getString("pid"), rs.getString("title_code"),
                rs.getString("first_name"), rs.getString("last_name"), rs.getString("sex_code"),
                rs.getDate("date_of_birth").toLocalDate(), rs.getBoolean("dob_estimated"), age(rs, today),
                rs.getString("nic"), rs.getString("preferred_language"), rs.getString("patient_type_default"),
                rs.getString("status"), rs.getString("allergy_status"), allergies, rs.getString("mobile"),
                rs.getString("email"), rs.getString("address"), rs.getString("city_code"), emergency,
                rs.getBoolean("pdpa"), rs.getLong("lock_version")), id)
            .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Transactional
    public PatientDetails update(long id, PatientUpdateRequest request, String userId, String ip) {
        PatientDetails before = get(id);
        List<FieldIssue> issues = check(before, request);
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        int rows = jdbc.update("UPDATE patient.patient SET patient_type_default = ?, lock_version = lock_version + 1 "
            + "WHERE id = ? AND lock_version = ?", request.patientType(), id, request.version());
        if (rows == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        jdbc.update("INSERT INTO patient.patient_contact (patient_id, mobile, email, address, city_code) "
            + "VALUES (?, ?, ?, ?, ?) ON CONFLICT (patient_id) DO UPDATE SET mobile = EXCLUDED.mobile, "
            + "email = EXCLUDED.email, address = EXCLUDED.address, city_code = EXCLUDED.city_code",
            id, request.mobile(), blankToNull(request.email()), blankToNull(request.address()),
            blankToNull(request.cityCode()));
        saveEmergencyContact(id, request.emergencyContact());
        PatientDetails after = get(id);

        List<String> changed = new ArrayList<>();
        changed(changed, "mobile", before.mobile(), after.mobile());
        changed(changed, "email", before.email(), after.email());
        changed(changed, "address", before.address(), after.address());
        changed(changed, "cityCode", before.cityCode(), after.cityCode());
        changed(changed, "patientType", before.patientType(), after.patientType());
        changed(changed, "emergencyContact", before.emergencyContact(), after.emergencyContact());
        audit.record(new AuditEvent(userId, null, ip, "PATIENT_UPDATED", ENTITY, String.valueOf(id),
            hash(before), hash(after), Map.of("pid", after.pid(), "fields", String.join(",", changed))));
        return after;
    }

    /** What is wrong with a change to this record; empty when nothing is. Writes nothing. */
    List<FieldIssue> check(PatientDetails before, PatientUpdateRequest request) {
        // A code already on the record stays acceptable after an admin deactivates it.
        String city = before.cityCode();
        String relationship = before.emergencyContact() == null ? null : before.emergencyContact().relationshipCode();
        RefCodes codes = (list, code) -> isActive(list, code) || ("city".equals(list) && code.equals(city))
            || ("relationship".equals(list) && code.equals(relationship));
        List<FieldIssue> issues = PatientRegistrationValidator.validateUpdate(request, loadRules(), codes);
        // A record that has an address or a city keeps at least one of them.
        if (blank(request.address()) && blank(request.cityCode())
                && !(blank(before.address()) && blank(before.cityCode()))) {
            issues = new ArrayList<>(issues);
            issues.add(FieldIssue.of("address", "NotBlank"));
        }
        return issues;
    }

    /**
     * What is wrong with a change whatever the record holds now: shape, size and formats. A change that passes can be
     * stored as a conflict. Codes and the address rule depend on the current record, so they are not judged here; the
     * resolution applies the change through {@link #update}, which does.
     */
    List<FieldIssue> checkStorable(PatientUpdateRequest request) {
        return PatientRegistrationValidator.validateUpdate(request, loadRules(),
            (list, code) -> code.length() <= CODE_MAX && code.indexOf('\u0000') < 0);
    }

    /** The patient's id, with the row locked until the caller's transaction ends. */
    Optional<Long> lockByPid(String pid) {
        return jdbc.queryForList("SELECT id FROM patient.patient WHERE pid = ? FOR UPDATE", Long.class, pid)
            .stream().findFirst();
    }

    @Transactional
    public PatientDetails noKnownAllergies(long id, String userId, String ip) {
        String status = lockAllergyStatus(id);
        if (AllergyStatus.NONE_KNOWN.name().equals(status)) {
            return get(id);
        }
        Integer active = jdbc.queryForObject("SELECT count(*) FROM patient.allergy WHERE patient_id = ? "
            + "AND state = 'ACTIVE'", Integer.class, id);
        if (AllergyStatus.RECORDED.name().equals(status) || (active != null && active > 0)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        setAllergyStatus(id, AllergyStatus.NONE_KNOWN);
        PatientDetails after = get(id);
        audit.record(new AuditEvent(userId, null, ip, "ALLERGY_NONE_KNOWN", ENTITY, String.valueOf(id), null, null,
            Map.of("pid", after.pid())));
        return after;
    }

    @Transactional
    public PatientDetails recordAllergy(long id, AllergyInput allergy, String userId, String ip) {
        List<FieldIssue> issues = PatientRegistrationValidator.validateAllergy(allergy, loadRules(), this::isActive);
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
        lockAllergyStatus(id);
        Long allergyId = jdbc.queryForObject("INSERT INTO patient.allergy (patient_id, substance, allergy_type_code, "
            + "reaction, severity_code, recorded_by) VALUES (?, ?, ?, ?, ?, ?) RETURNING id", Long.class, id,
            allergy.substance().strip(), blankToNull(allergy.allergyTypeCode()), blankToNull(allergy.reaction()),
            blankToNull(allergy.severityCode()), Long.parseLong(userId));
        setAllergyStatus(id, AllergyStatus.RECORDED);
        PatientDetails after = get(id);
        audit.record(new AuditEvent(userId, null, ip, "ALLERGY_RECORDED", ENTITY, String.valueOf(id), null, null,
            Map.of("pid", after.pid(), "allergyId", String.valueOf(allergyId))));
        return after;
    }

    /** Locks the patient row, so the two allergy actions cannot pass each other. */
    private String lockAllergyStatus(long id) {
        return jdbc.queryForList("SELECT allergy_status FROM patient.patient WHERE id = ? FOR UPDATE", String.class,
            id).stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private void setAllergyStatus(long id, AllergyStatus status) {
        jdbc.update("UPDATE patient.patient SET allergy_status = ? WHERE id = ?", status.name(), id);
    }

    private void saveEmergencyContact(long patientId, EmergencyContactInput contact) {
        if (contact == null) {
            return;
        }
        int rows = jdbc.update("UPDATE patient.emergency_contact SET name = ?, relationship_code = ?, phone = ? "
            + "WHERE id = (SELECT min(id) FROM patient.emergency_contact WHERE patient_id = ?)",
            contact.name().strip(), contact.relationshipCode(), contact.phone(), patientId);
        if (rows == 0) {
            jdbc.update("INSERT INTO patient.emergency_contact (patient_id, name, relationship_code, phone) "
                + "VALUES (?, ?, ?, ?)", patientId, contact.name().strip(), contact.relationshipCode(),
                contact.phone());
        }
    }

    private RegistrationRules loadRules() {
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

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), NumberSequenceService.HOSPITAL_ZONE);
    }

    private static int age(ResultSet rs, LocalDate today) throws SQLException {
        return Period.between(rs.getDate("date_of_birth").toLocalDate(), today).getYears();
    }

    private static void changed(List<String> fields, String name, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            fields.add(name);
        }
    }

    private static String hash(PatientDetails p) {
        String text = String.join("\u0001", String.valueOf(p.mobile()), String.valueOf(p.email()),
            String.valueOf(p.address()), String.valueOf(p.cityCode()), p.patientType(),
            String.valueOf(p.emergencyContact()));
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String blankToNull(String value) {
        return blank(value) ? null : value;
    }
}
