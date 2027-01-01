package com.zettab.ahms.treatment;


import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.identity.UserName;
import com.zettab.ahms.identity.UserNameService;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Therapy rooms and therapists, which sessions are booked on (AHMS-65). Never deleted, only taken out of use. */
@Service
public class TherapyResourceService {

    private static final String ROOM_TYPES = "therapy_room_type";
    private static final String GENDERS = "gender";

    private final JdbcTemplate jdbc;
    private final UserNameService users;
    private final ReferenceDataService referenceData;
    private final AuditService audit;

    TherapyResourceService(JdbcTemplate jdbc, UserNameService users, ReferenceDataService referenceData,
            AuditService audit) {
        this.jdbc = jdbc;
        this.users = users;
        this.referenceData = referenceData;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<TherapyRoomView> rooms() {
        return jdbc.query("SELECT id, name, room_type_code, active, lock_version FROM treatment.therapy_room "
                + "ORDER BY lower(name)",
            (rs, i) -> new TherapyRoomView(rs.getLong("id"), rs.getString("name"), rs.getString("room_type_code"),
                rs.getBoolean("active"), rs.getLong("lock_version")));
    }

    @Transactional
    public TherapyRoomView addRoom(TherapyRoomRequest request, String userId) {
        requireKnown(ROOM_TYPES, request.roomType(), null, "roomType");
        long id;
        try {
            id = jdbc.queryForObject("INSERT INTO treatment.therapy_room (name, room_type_code, active) "
                + "VALUES (?, ?, ?) RETURNING id", Long.class, request.name(), request.roomType(), request.active());
        } catch (DuplicateKeyException e) {
            throw new TherapyResourceConflictException("A therapy room with this name already exists");
        }
        record(userId, "THERAPY_ROOM_CREATED", "therapy_room", id, request.active());
        return room(id);
    }

    @Transactional
    public TherapyRoomView changeRoom(long id, TherapyRoomRequest request, String userId) {
        TherapyRoomView before = room(id);
        requireKnown(ROOM_TYPES, request.roomType(), before.roomType(), "roomType");
        requireVersion(request.version());
        int rows;
        try {
            rows = jdbc.update("UPDATE treatment.therapy_room SET name = ?, room_type_code = ?, active = ?, "
                + "lock_version = lock_version + 1 WHERE id = ? AND lock_version = ?", request.name(),
                request.roomType(), request.active(), id, request.version());
        } catch (DuplicateKeyException e) {
            throw new TherapyResourceConflictException("A therapy room with this name already exists");
        }
        requireChanged(rows);
        record(userId, "THERAPY_ROOM_CHANGED", "therapy_room", id, request.active());
        return room(id);
    }

    @Transactional(readOnly = true)
    public List<TherapistView> therapists() {
        List<TherapistView> rows = jdbc.query("SELECT id, user_id, gender_code, active, lock_version "
                + "FROM treatment.therapist_profile ORDER BY id",
            (rs, i) -> new TherapistView(rs.getLong("id"), rs.getLong("user_id"), null, rs.getString("gender_code"),
                rs.getBoolean("active"), rs.getLong("lock_version")));
        Map<Long, String> names = users.names(rows.stream().map(TherapistView::userId).toList());
        return rows.stream().map(t -> new TherapistView(t.id(), t.userId(), names.get(t.userId()), t.genderCode(),
            t.active(), t.version())).toList();
    }

    /** Accounts that can still be given a profile. */
    @Transactional(readOnly = true)
    public List<UserName> usersWithoutProfile() {
        Set<Long> taken = new HashSet<>(jdbc.queryForList("SELECT user_id FROM treatment.therapist_profile",
            Long.class));
        return users.enabled().stream().filter(user -> !taken.contains(user.id())).toList();
    }

    @Transactional
    public TherapistView addTherapist(TherapistRequest request, String userId) {
        if (request.userId() == null) {
            throw invalid("userId", "NotNull");
        }
        if (!users.isEnabled(request.userId())) {
            throw invalid("userId", "Unknown");
        }
        requireKnown(GENDERS, request.genderCode(), null, "genderCode");
        List<Long> id = jdbc.queryForList("INSERT INTO treatment.therapist_profile (user_id, gender_code, active) "
            + "VALUES (?, ?, ?) ON CONFLICT (user_id) DO NOTHING RETURNING id", Long.class, request.userId(),
            request.genderCode(), request.active());
        if (id.isEmpty()) {
            throw new TherapyResourceConflictException("The user already has a therapist profile");
        }
        record(userId, "THERAPIST_PROFILE_CREATED", "therapist_profile", id.get(0), request.active());
        return therapist(id.get(0));
    }

    @Transactional
    public TherapistView changeTherapist(long id, TherapistRequest request, String userId) {
        requireKnown(GENDERS, request.genderCode(), therapist(id).genderCode(), "genderCode");
        requireVersion(request.version());
        requireChanged(jdbc.update("UPDATE treatment.therapist_profile SET gender_code = ?, active = ?, "
            + "lock_version = lock_version + 1 WHERE id = ? AND lock_version = ?", request.genderCode(),
            request.active(), id, request.version()));
        record(userId, "THERAPIST_PROFILE_CHANGED", "therapist_profile", id, request.active());
        return therapist(id);
    }

    private TherapyRoomView room(long id) {
        return rooms().stream().filter(room -> room.id() == id).findFirst()
            .orElseThrow(TherapyResourceNotFoundException::new);
    }

    private TherapistView therapist(long id) {
        return therapists().stream().filter(therapist -> therapist.id() == id).findFirst()
            .orElseThrow(TherapyResourceNotFoundException::new);
    }

    /** An item in use; the one already stored may stay after it was retired. */
    private void requireKnown(String list, String code, String current, String field) {
        if (!code.equals(current) && !referenceData.isActive(list, code)) {
            throw invalid(field, "UnknownCode");
        }
    }

    private static void requireVersion(Long version) {
        if (version == null) {
            throw invalid("version", "NotNull");
        }
    }

    private static void requireChanged(int rows) {
        if (rows == 0) {
            throw new TherapyResourceConflictException("It was changed by someone else");
        }
    }

    private void record(String userId, String action, String entity, long id, boolean active) {
        audit.record(new AuditEvent(userId, null, null, action, entity, String.valueOf(id), null, null,
            Map.of("active", String.valueOf(active))));
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }
}
