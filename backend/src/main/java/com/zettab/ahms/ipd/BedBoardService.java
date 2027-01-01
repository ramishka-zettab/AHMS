package com.zettab.ahms.ipd;

import com.zettab.ahms.billing.PayerType;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.patient.PatientName;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.patient.PatientViewLog;
import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.DataScope;
import com.zettab.ahms.security.ScopeViolationException;
import com.zettab.ahms.sync.ChangeContext;
import com.zettab.ahms.sync.DeviceService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The bed board (AHMS-79). A limited {@code bed.allocate} shows which beds are available in every ward and no patient. A
 * full one shows the user's own wards with their patients, and every ward to who may also admit patients.
 */
@Service
public class BedBoardService {

    static final String KEY = "bed.allocate";
    private static final String ADMIT = "admission.create";

    private final JdbcTemplate jdbc;
    private final BedStateService states;
    private final PatientRecordService patients;
    private final PatientViewLog views;
    private final DeviceService devices;
    private final Clock clock;

    BedBoardService(JdbcTemplate jdbc, BedStateService states, PatientRecordService patients, PatientViewLog views,
            DeviceService devices, Clock clock) {
        this.jdbc = jdbc;
        this.states = states;
        this.patients = patients;
        this.views = views;
        this.devices = devices;
        this.clock = clock;
    }

    /** The board for the screen. Whom it shows is audited once a day. */
    @Transactional
    public BedBoard board(AhmsPrincipal principal, String ip) {
        List<Row> rows = rows(principal);
        views.record("bed-board", principal.userId(), ip,
            rows.stream().map(Row::patientId).filter(Objects::nonNull).toList());
        return board(principal, rows);
    }

    /** The same board, for a computer to keep; the sync layer audits the sending. */
    @Transactional(readOnly = true)
    public BedBoard kept(AhmsPrincipal principal) {
        return board(principal, rows(principal));
    }

    @Transactional
    public void change(long bedId, BedStateRequest request, AhmsPrincipal principal, String ip) {
        requireBed(bedId, principal);
        states.change(bedId, request, new BedStateService.By(principal.userId(), null, ip, clock.instant()));
    }

    /**
     * A change made without a connection. Only the ward's main computer may make one (Q30), so that two computers never
     * give away the same bed.
     */
    @Transactional
    public void changeOffline(long bedId, BedStateRequest request, ChangeContext context) {
        String ward = requireBed(bedId, context.principal());
        if (!devices.isWardMain(context.deviceId(), ward)) {
            throw new NotWardMainException();
        }
        states.change(bedId, request, new BedStateService.By(context.principal().userId(), context.deviceId(),
            context.ipAddress(), context.eventAt()));
    }

    /** The code of the bed's ward. A bed of a ward the user does not see is unknown to them. */
    private String requireBed(long bedId, AhmsPrincipal principal) {
        if (!principal.holds(KEY) || principal.isLimited(KEY)) {
            throw new ScopeViolationException(KEY);
        }
        String ward = jdbc.queryForList("SELECT w.code FROM ipd.bed b JOIN ipd.room r ON r.id = b.room_id "
                + "JOIN ipd.ward w ON w.id = r.ward_id WHERE b.id = ? AND b.active AND r.active AND w.active",
            String.class, bedId).stream().findFirst().orElseThrow(IpdNotFoundException::new);
        if (!everyWard(principal) && !DataScope.of(principal).wardIds().contains(ward)) {
            throw new IpdNotFoundException();
        }
        return ward;
    }

    private static boolean everyWard(AhmsPrincipal principal) {
        return principal.isLimited(KEY) || (principal.holds(ADMIT) && !principal.isLimited(ADMIT));
    }

    private List<Row> rows(AhmsPrincipal principal) {
        boolean withPatients = !principal.isLimited(KEY);
        List<Object> args = new ArrayList<>();
        String wards = "";
        if (!everyWard(principal)) {
            args.add(DataScope.of(principal).wardIds().toArray(String[]::new));
            wards = " AND w.code = ANY (?)";
        }
        return jdbc.query("SELECT w.code, w.name, w.ward_type, w.sex_code, b.id, r.room_no, r.air_conditioned, "
                + "b.bed_no, b.state, b.state_mark, " + WardSetupService.REASON + " AS reason, a.patient_id, "
                + "a.admitted_at, a.expected_discharge_date "
                + "FROM ipd.bed b JOIN ipd.room r ON r.id = b.room_id JOIN ipd.ward w ON w.id = r.ward_id "
                + "LEFT JOIN ipd.bed_allocation al ON al.bed_id = b.id AND upper_inf(al.during) "
                + "LEFT JOIN ipd.admission a ON a.id = al.admission_id "
                + "WHERE b.active AND r.active AND w.active" + wards + " ORDER BY lower(w.name), r.room_no, b.bed_no",
            (rs, row) -> new Row(new BedBoard.Ward(rs.getString("code"), rs.getString("name"),
                PayerType.valueOf(rs.getString("ward_type")), rs.getString("sex_code"), List.of()), rs.getLong("id"),
                rs.getString("room_no"), rs.getBoolean("air_conditioned"), rs.getString("bed_no"),
                BedState.valueOf(rs.getString("state")), withPatients ? rs.getString("reason") : null,
                rs.getObject("state_mark", UUID.class),
                withPatients ? rs.getObject("patient_id", Long.class) : null, day(rs.getTimestamp("admitted_at")),
                rs.getObject("expected_discharge_date", LocalDate.class)), args.toArray());
    }

    private BedBoard board(AhmsPrincipal principal, List<Row> rows) {
        Map<Long, PatientName> names = patients.names(rows.stream().map(Row::patientId).filter(Objects::nonNull)
            .toList());
        LocalDate today = LocalDate.ofInstant(clock.instant(), NumberSequenceService.HOSPITAL_ZONE);
        Map<BedBoard.Ward, List<BedBoard.Bed>> wards = new LinkedHashMap<>();
        for (Row row : rows) {
            wards.computeIfAbsent(row.ward(), ward -> new ArrayList<>()).add(new BedBoard.Bed(row.id(), row.roomNo(),
                row.airConditioned(), row.bedNo(), row.state(), row.reason(),
                row.mark(), patient(row, names, today)));
        }
        boolean full = !principal.isLimited(KEY);
        return new BedBoard(full, full, clock.instant(), wards.entrySet().stream().map(e -> new BedBoard.Ward(e.getKey().code(),
            e.getKey().name(), e.getKey().wardType(), e.getKey().sexCode(), e.getValue())).toList());
    }

    private static BedBoard.Patient patient(Row row, Map<Long, PatientName> names, LocalDate today) {
        if (row.patientId() == null) {
            return null;
        }
        PatientName name = names.get(row.patientId());
        return new BedBoard.Patient(name.pid(), name.name(), dayOf(row.admitted(), today),
            row.expectedDischarge() == null ? null : dayOf(row.admitted(), row.expectedDischarge()));
    }

    private static LocalDate day(Timestamp moment) {
        return moment == null ? null : LocalDate.ofInstant(moment.toInstant(), NumberSequenceService.HOSPITAL_ZONE);
    }

    private static long dayOf(LocalDate admitted, LocalDate date) {
        return ChronoUnit.DAYS.between(admitted, date) + 1;
    }

    private record Row(BedBoard.Ward ward, long id, String roomNo, boolean airConditioned, String bedNo, BedState state,
            String reason, UUID mark, Long patientId, LocalDate admitted, LocalDate expectedDischarge) {
    }

    /** The computer is not the main computer of the bed's ward. */
    static class NotWardMainException extends RuntimeException {
    }
}
