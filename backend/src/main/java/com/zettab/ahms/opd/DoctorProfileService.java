package com.zettab.ahms.opd;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.identity.UserName;
import com.zettab.ahms.identity.UserNameService;
import com.zettab.ahms.refdata.RefItem;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Doctor profiles: one per user account, never deleted, only made inactive. Audit rows carry ids only. */
@Service
public class DoctorProfileService {

    private static final String GENDERS = "gender";
    private static final String SELECT = "SELECT id, user_id, registration_number, title, room, gender_code, active, "
        + "lock_version FROM opd.doctor_profile";

    private final JdbcTemplate jdbc;
    private final UserNameService users;
    private final ReferenceDataService referenceData;
    private final AuditService audit;

    DoctorProfileService(JdbcTemplate jdbc, UserNameService users, ReferenceDataService referenceData,
            AuditService audit) {
        this.jdbc = jdbc;
        this.users = users;
        this.referenceData = referenceData;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<DoctorProfileView> list() {
        return views(jdbc.query(SELECT + " ORDER BY room NULLS LAST, id", DoctorProfileService::map));
    }

    @Transactional(readOnly = true)
    public List<UserName> usersWithoutProfile() {
        Set<Long> taken = new HashSet<>(jdbc.queryForList("SELECT user_id FROM opd.doctor_profile", Long.class));
        return users.enabled().stream().filter(u -> !taken.contains(u.id())).toList();
    }

    @Transactional
    public DoctorProfileView create(DoctorProfileRequest request, String userId) {
        if (request.userId() == null) {
            throw invalid("userId", "NotNull");
        }
        if (!users.isEnabled(request.userId())) {
            throw invalid("userId", "Unknown");
        }
        requireGender(request.genderCode(), null);
        List<Long> id = jdbc.queryForList("INSERT INTO opd.doctor_profile (user_id, registration_number, title, "
                + "room, gender_code, active) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (user_id) DO NOTHING "
                + "RETURNING id", Long.class, request.userId(), request.registrationNumber().strip(),
            clean(request.title()), clean(request.room()), clean(request.genderCode()), request.active());
        if (id.isEmpty()) {
            throw new DoctorConflictException("The user already has a doctor profile");
        }
        record(userId, "DOCTOR_PROFILE_CREATED", id.get(0), request.active());
        return find(id.get(0));
    }

    @Transactional
    public DoctorProfileView update(long id, DoctorProfileRequest request, String userId) {
        Row before = jdbc.query(SELECT + " WHERE id = ? FOR NO KEY UPDATE", DoctorProfileService::map, id)
            .stream().findFirst().orElseThrow(DoctorNotFoundException::new);
        if (request.version() == null) {
            throw invalid("version", "NotNull");
        }
        if (request.version() != before.version()) {
            throw new DoctorConflictException("The profile was changed by someone else");
        }
        requireGender(request.genderCode(), before.genderCode());
        jdbc.update("UPDATE opd.doctor_profile SET registration_number = ?, title = ?, room = ?, gender_code = ?, "
                + "active = ?, lock_version = lock_version + 1 WHERE id = ?", request.registrationNumber().strip(),
            clean(request.title()), clean(request.room()), clean(request.genderCode()), request.active(), id);
        record(userId, "DOCTOR_PROFILE_UPDATED", id, request.active());
        return find(id);
    }

    /** An active item of the list; the one already stored may stay after it is retired. */
    private void requireGender(String code, String current) {
        String chosen = clean(code);
        if (chosen == null || Objects.equals(chosen, current)) {
            return;
        }
        boolean known = referenceData.find(GENDERS).stream().flatMap(list -> list.items().stream())
            .filter(RefItem::active).anyMatch(item -> item.code().equals(chosen));
        if (!known) {
            throw invalid("genderCode", "UnknownCode");
        }
    }

    private DoctorProfileView find(long id) {
        return views(jdbc.query(SELECT + " WHERE id = ?", DoctorProfileService::map, id)).get(0);
    }

    private List<DoctorProfileView> views(List<Row> rows) {
        Map<Long, String> names = users.names(rows.stream().map(Row::userId).toList());
        return rows.stream()
            .map(r -> new DoctorProfileView(r.id(), r.userId(), names.get(r.userId()), r.registrationNumber(),
                r.title(), r.room(), r.genderCode(), r.active(),
                r.version()))
            .toList();
    }

    private void record(String userId, String action, long id, boolean active) {
        audit.record(new AuditEvent(userId, null, null, action, "doctor_profile", String.valueOf(id), null, null,
            Map.of("active", String.valueOf(active))));
    }

    private static Row map(ResultSet rs, int row) throws SQLException {
        return new Row(rs.getLong("id"), rs.getLong("user_id"), rs.getString("registration_number"),
            rs.getString("title"), rs.getString("room"), rs.getString("gender_code"), rs.getBoolean("active"),
            rs.getLong("lock_version"));
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    private record Row(long id, long userId, String registrationNumber, String title, String room, String genderCode,
            boolean active, long version) {
    }
}
