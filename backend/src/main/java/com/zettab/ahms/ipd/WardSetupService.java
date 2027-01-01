package com.zettab.ahms.ipd;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The hospital's wards, rooms and beds (AHMS-74). Never deleted, only taken out of use. */
@Service
public class WardSetupService {

    /** SQL for why bed {@code b} is reserved or blocked: the reason of its last change. */
    static final String REASON = "CASE WHEN b.state IN ('RESERVED', 'BLOCKED') THEN (SELECT c.reason "
        + "FROM ipd.bed_state_change c WHERE c.bed_id = b.id ORDER BY c.id DESC LIMIT 1) END";
    private static final String GENDERS = "gender";
    /** A paying room is called by its room number, so its one bed needs no name of its own. */
    private static final String ONLY_BED = "1";

    private final JdbcTemplate jdbc;
    private final BedStateService states;
    private final ReferenceDataService referenceData;
    private final AuditService audit;
    private final Clock clock;

    WardSetupService(JdbcTemplate jdbc, BedStateService states, ReferenceDataService referenceData, AuditService audit,
            Clock clock) {
        this.jdbc = jdbc;
        this.states = states;
        this.referenceData = referenceData;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<WardView> wards() {
        Map<Long, List<WardView.Bed>> beds = jdbc.query("SELECT b.id, b.room_id, b.bed_no, b.state, b.state_mark, b.active, "
                    + "b.lock_version, " + REASON + " AS reason FROM ipd.bed b ORDER BY b.bed_no",
                (rs, row) -> Map.entry(rs.getLong("room_id"), new WardView.Bed(rs.getLong("id"), rs.getString("bed_no"),
                    BedState.valueOf(rs.getString("state")), rs.getString("reason"),
                    rs.getObject("state_mark", UUID.class), rs.getBoolean("active"),
                    rs.getLong("lock_version")))).stream()
            .collect(Collectors.groupingBy(Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue,
                Collectors.toList())));
        Map<Long, List<WardView.Room>> rooms = jdbc.query("SELECT id, ward_id, room_no, air_conditioned, active, "
                    + "lock_version FROM ipd.room ORDER BY room_no",
                (rs, row) -> Map.entry(rs.getLong("ward_id"), new WardView.Room(rs.getLong("id"),
                    rs.getString("room_no"), rs.getBoolean("air_conditioned"), rs.getBoolean("active"),
                    rs.getLong("lock_version"), beds.getOrDefault(rs.getLong("id"), List.of())))).stream()
            .collect(Collectors.groupingBy(Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue,
                Collectors.toList())));
        return jdbc.query("SELECT id, code, name, ward_type, sex_code, active, lock_version FROM ipd.ward "
                + "ORDER BY lower(name)",
            (rs, row) -> new WardView(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                PayerType.valueOf(rs.getString("ward_type")), rs.getString("sex_code"), rs.getBoolean("active"),
                rs.getLong("lock_version"), rooms.getOrDefault(rs.getLong("id"), List.of())));
    }

    @Transactional
    public long addWard(WardRequest request, String userId) {
        requireSex(request, null);
        long id = saved(request.active(), () -> jdbc.queryForObject("INSERT INTO ipd.ward (code, name, ward_type, "
                + "sex_code, active) VALUES (?, ?, ?, ?, ?) RETURNING id", Long.class, request.code(), request.name(),
            request.wardType().name(), request.sexCode(), request.active()));
        record(userId, "WARD_CREATED", "ward", id, request.active());
        return id;
    }

    /** The code and the kind are fixed: users are assigned to the code, and past stays keep their meaning. */
    @Transactional
    public void changeWard(long id, WardRequest request, String userId) {
        WardView before = wards().stream().filter(ward -> ward.id() == id).findFirst()
            .orElseThrow(IpdNotFoundException::new);
        if (!before.code().equals(request.code())) {
            throw invalid("code", "Immutable");
        }
        if (before.wardType() != request.wardType()) {
            throw invalid("wardType", "Immutable");
        }
        requireSex(request, before.sexCode());
        requireChanged(saved(request.active(), () -> jdbc.update("UPDATE ipd.ward SET name = ?, sex_code = ?, "
                + "active = ?, lock_version = lock_version + 1 WHERE id = ? AND lock_version = ?", request.name(),
            request.sexCode(), request.active(), id, version(request.version()))));
        record(userId, "WARD_CHANGED", "ward", id, request.active());
    }

    /** A paying room has one patient, so it comes with its one bed. */
    @Transactional
    public long addRoom(long wardId, RoomRequest request, String userId) {
        PayerType kind = jdbc.query("SELECT ward_type FROM ipd.ward WHERE id = ?",
                (rs, row) -> PayerType.valueOf(rs.getString("ward_type")), wardId).stream().findFirst()
            .orElseThrow(IpdNotFoundException::new);
        long id = saved(request.active(), () -> jdbc.queryForObject("INSERT INTO ipd.room (ward_id, room_no, "
                + "air_conditioned, active) VALUES (?, ?, ?, ?) RETURNING id", Long.class, wardId, request.roomNo(),
            request.airConditioned(), request.active()));
        if (kind == PayerType.PAYING) {
            jdbc.update("INSERT INTO ipd.bed (room_id, bed_no) VALUES (?, ?)", id, ONLY_BED);
        }
        record(userId, "ROOM_CREATED", "room", id, request.active());
        return id;
    }

    @Transactional
    public void changeRoom(long id, RoomRequest request, String userId) {
        requireExists("SELECT EXISTS (SELECT 1 FROM ipd.room WHERE id = ?)", id);
        requireChanged(saved(request.active(), () -> jdbc.update("UPDATE ipd.room SET room_no = ?, "
                + "air_conditioned = ?, active = ?, lock_version = lock_version + 1 WHERE id = ? AND lock_version = ?",
            request.roomNo(), request.airConditioned(), request.active(), id, version(request.version()))));
        record(userId, "ROOM_CHANGED", "room", id, request.active());
    }

    @Transactional
    public long addBed(long roomId, BedRequest request, String userId) {
        requireSharedRoom("r.id", roomId);
        long id = saved(request.active(), () -> jdbc.queryForObject("INSERT INTO ipd.bed (room_id, bed_no, active) "
            + "VALUES (?, ?, ?) RETURNING id", Long.class, roomId, request.bedNo(), request.active()));
        record(userId, "BED_CREATED", "bed", id, request.active());
        return id;
    }

    @Transactional
    public void changeBed(long id, BedRequest request, String userId) {
        requireSharedRoom("b.id", id);
        requireChanged(saved(request.active(), () -> jdbc.update("UPDATE ipd.bed SET bed_no = ?, active = ?, "
                + "lock_version = lock_version + 1 WHERE id = ? AND lock_version = ?", request.bedNo(),
            request.active(), id, version(request.version()))));
        record(userId, "BED_CHANGED", "bed", id, request.active());
    }

    /** Setup only blocks and unblocks; the rest is daily work on the bed board. */
    @Transactional
    public void changeBedState(long id, BedStateRequest request, String userId, String ip) {
        if (request.to() != BedState.BLOCKED && request.from() != BedState.BLOCKED) {
            throw invalid("to", "invalid");
        }
        states.change(id, request, new BedStateService.By(userId, null, ip, clock.instant()));
    }

    private void requireSex(WardRequest request, String current) {
        if (request.sexCode() == null) {
            if (request.wardType() == PayerType.NON_PAYING) {
                throw invalid("sexCode", "NotNull");
            }
        } else if (!request.sexCode().equals(current) && !referenceData.isActive(GENDERS, request.sexCode())) {
            throw invalid("sexCode", "UnknownCode");
        }
    }

    /** A paying room's bed is its room: it is set up with the room. */
    private void requireSharedRoom(String column, long id) {
        PayerType kind = jdbc.query("SELECT w.ward_type FROM ipd.room r JOIN ipd.ward w ON w.id = r.ward_id "
                    + "LEFT JOIN ipd.bed b ON b.room_id = r.id WHERE " + column + " = ? LIMIT 1",
                (rs, row) -> PayerType.valueOf(rs.getString("ward_type")), id).stream().findFirst()
            .orElseThrow(IpdNotFoundException::new);
        if (kind == PayerType.PAYING) {
            throw invalid("bedNo", "OneBed");
        }
    }

    private void requireExists(String sql, long id) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, id))) {
            throw new IpdNotFoundException();
        }
    }

    /** Runs the statement and words what the database refuses: a name in use, or a patient still in a bed. */
    private static long saved(boolean active, LongSupplier statement) {
        try {
            return statement.getAsLong();
        } catch (DuplicateKeyException e) {
            String message = String.valueOf(e.getMessage());
            throw invalid(message.contains("ward_code") || message.contains("ward_lower_code") ? "code"
                : message.contains("ward_lower_name") ? "name" : message.contains("bed_") ? "bedNo" : "roomNo",
                "NameTaken");
        } catch (DataIntegrityViolationException e) {
            if (!active) {
                throw invalid("active", "Occupied");
            }
            throw e;
        }
    }

    private static long version(Long version) {
        if (version == null) {
            throw invalid("version", "NotNull");
        }
        return version;
    }

    private static void requireChanged(long rows) {
        if (rows == 0) {
            throw new IpdConflictException();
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
