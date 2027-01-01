package com.zettab.ahms.treatment;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.billing.Charge;
import com.zettab.ahms.billing.ChargeKind;
import com.zettab.ahms.billing.ChargeRequest;
import com.zettab.ahms.billing.ChargeService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.opd.Visit;
import com.zettab.ahms.opd.VisitService;
import com.zettab.ahms.patient.PatientName;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.settings.SettingKeys;
import com.zettab.ahms.settings.SettingsService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.shared.paging.PageResult;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Packages sold to patients (AHMS-53): bought once and charged once. A day with a completed or partial session uses one
 * package session, however many therapies it had, and sends no charge. Audit rows carry ids, never the reason text. The rules of a use are also kept by the database
 * (V056, V065).
 */
@Service
public class EntitlementService {

    private static final String SOURCE_MODULE = "treatment";
    private static final String CHARGE_KEY_PREFIX = "treatment-package-";
    private static final String NUMBER = "PACKAGE";
    private static final String ENTITY = "package_entitlement";
    /** With no such setting no package is "nearly used up": what is left is never below zero. */
    private static final int NEVER_NEARLY_USED = -1;

    private static final String ROWS = "SELECT e.id, e.entitlement_no, e.patient_id, e.sessions_total, e.valid_from, "
        + "e.valid_to, e.charge_id, p.name_en, p.name_si, p.name_ta, u.used, e.cancelled_at IS NULL AND u.used = 0 "
        + "AND COALESCE((e.created_at AT TIME ZONE ?)::date + ?::integer >= ?::date, false) AS cancellable, "
        + "CASE WHEN e.cancelled_at IS NOT NULL THEN 'CANCELLED' WHEN u.used >= e.sessions_total THEN 'USED_UP' "
        + "WHEN e.valid_to < ?::date THEN 'EXPIRED' WHEN e.sessions_total - u.used <= ? THEN 'NEARLY_USED' "
        + "ELSE 'ACTIVE' END AS state "
        + "FROM treatment.package_entitlement e JOIN treatment.package_def p ON p.id = e.package_id "
        + "CROSS JOIN LATERAL (SELECT count(DISTINCT treatment.session_day(s.starts_at)) AS used "
        + "FROM treatment.entitlement_usage n JOIN treatment.therapy_session s ON s.id = n.session_id "
        + "WHERE n.entitlement_id = e.id) u";

    private final JdbcTemplate jdbc;
    private final PackageService packages;
    private final PatientRecordService patients;
    private final VisitService visits;
    private final ChargeService charges;
    private final NumberSequenceService numbers;
    private final SettingsService settings;
    private final AuditService audit;
    private final Clock clock;

    EntitlementService(JdbcTemplate jdbc, PackageService packages, PatientRecordService patients, VisitService visits,
            ChargeService charges, NumberSequenceService numbers, SettingsService settings, AuditService audit,
            Clock clock) {
        this.jdbc = jdbc;
        this.packages = packages;
        this.patients = patients;
        this.visits = visits;
        this.charges = charges;
        this.numbers = numbers;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
    }

    /** The patient with exactly this number, today's visits, and what can be sold. */
    @Transactional
    public SaleOffer offer(String pid, String userId, String ip) {
        long patient = patients.idOfPid(pid.strip()).orElseThrow(PackageNotFoundException::new);
        PatientName name = patients.names(List.of(patient)).get(patient);
        recordPatientView(patient, name.pid(), "package-sale", userId, ip);
        return new SaleOffer(name.pid(), name.name(), visits.on(patient, today()).stream()
            .map(v -> new SaleOffer.Visit(v.id(), v.visitNo(), v.visitType())).toList(),
            packages.onSale(), settings.integer(SettingKeys.LIMITS_PACKAGE_VALIDITY).orElse(null));
    }

    /** Sells at one of today's visits. */
    @Transactional
    public EntitlementView sellAtVisit(SaleRequest request, String userId) {
        // A retry after midnight must still find its sale, so the day is checked for a new one only.
        Visit visit = visits.get(request.visitId())
            .filter(v -> v.visitDate().equals(today()) || soldBy(request.requestKey()).isPresent())
            .orElseThrow(() -> invalid("visitId", "Unknown"));
        return sell(new PackageSale(visit.patientId(), visit.id(), null, visit.visitType(), request.packageId(),
            request.requestKey(), userId));
    }

    /**
     * Sells one package and sends its one charge, in the caller's transaction. The same request again returns the
     * package already sold. For the admission wizard (AHMS-82) and for {@link #sellAtVisit}.
     *
     * @throws InvalidInputException    when the package is not on sale, has no price for a paying patient, the patient
     *                                  is not active, or no admin has set how long a package is valid
     * @throws PackageConflictException when the request key already sold something else
     */
    @Transactional
    public EntitlementView sell(PackageSale sale) {
        Optional<Sold> earlier = soldBy(sale.requestKey());
        if (earlier.isPresent()) {
            return sameAs(earlier.get(), sale);
        }
        PackageView sold = packages.onSale().stream().filter(p -> p.id() == sale.packageId()).findFirst()
            .orElseThrow(() -> invalid("packageId", "Unknown"));
        if (patients.activeDefaultType(sale.patientId()).isEmpty()) {
            throw invalid("patientId", "Unknown");
        }
        int validity = settings.integer(SettingKeys.LIMITS_PACKAGE_VALIDITY)
            .orElseThrow(() -> invalid("packageValidity", "NotSet"));
        LocalDate today = today();
        List<Long> inserted = jdbc.queryForList("INSERT INTO treatment.package_entitlement (entitlement_no, "
                + "patient_id, package_id, visit_id, admission_id, sessions_total, valid_from, valid_to, request_key, "
                + "created_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT (request_key) DO NOTHING RETURNING id", Long.class, numbers.next(NUMBER),
            sale.patientId(), sold.id(), sale.visitId(), sale.admissionId(), sold.sessions(), today,
            today.plusDays(validity - 1L), sale.requestKey(), sale.userId(), Timestamp.from(clock.instant()));
        if (inserted.isEmpty()) {
            // The same request was running at the same moment and committed first.
            return sameAs(soldBy(sale.requestKey()).orElseThrow(), sale);
        }
        long id = inserted.get(0);
        Optional<Charge> charge = charges.emit(new ChargeRequest(sale.patientId(), sale.visitId(), sale.admissionId(),
            sale.payerType(), SOURCE_MODULE, String.valueOf(id), CHARGE_KEY_PREFIX + id, ChargeKind.PACKAGE,
            sold.nameEn(), BigDecimal.ONE, sold.priceItemId(), today, false, sale.userId()));
        charge.ifPresent(c -> jdbc.update("UPDATE treatment.package_entitlement SET charge_id = ? WHERE id = ?",
            c.id(), id));
        record("PACKAGE_SOLD", id, sale.userId(), Map.of("packageId", String.valueOf(sold.id())));
        return find(id);
    }

    @Transactional
    public PageResult<EntitlementView> search(EntitlementSearchRequest request, PageQuery page, String userId,
            String ip) {
        List<Object> args = new ArrayList<>(rowArgs());
        StringBuilder from = new StringBuilder(" FROM (").append(ROWS).append(") r WHERE true");
        if (request.pid() != null && !request.pid().isBlank()) {
            Optional<Long> patient = patients.idOfPid(request.pid().strip());
            if (patient.isEmpty()) {
                return PageResult.of(List.of(), page, 0);
            }
            recordPatientView(patient.get(), request.pid().strip(), "packages", userId, ip);
            from.append(" AND patient_id = ?");
            args.add(patient.get());
        }
        if (request.state() != null) {
            from.append(" AND state = ?");
            args.add(request.state().name());
        }
        Long total = jdbc.queryForObject("SELECT count(*)" + from, Long.class, args.toArray());
        args.add(page.size());
        args.add((long) page.page() * page.size());
        return PageResult.of(views("SELECT *" + from + " ORDER BY id DESC LIMIT ? OFFSET ?", args), page,
            total == null ? 0 : total);
    }

    /** Every package of a patient, newest first. */
    @Transactional(readOnly = true)
    public List<EntitlementView> ofPatient(long patientId) {
        List<Object> args = new ArrayList<>(rowArgs());
        args.add(patientId);
        return views(ROWS + " WHERE e.patient_id = ? ORDER BY e.id DESC", args);
    }

    /** The days that used a session of the package. */
    @Transactional(readOnly = true)
    public Set<LocalDate> usedDays(long entitlementId) {
        return Set.copyOf(jdbc.queryForList("SELECT DISTINCT treatment.session_day(s.starts_at) "
            + "FROM treatment.entitlement_usage u JOIN treatment.therapy_session s ON s.id = u.session_id "
            + "WHERE u.entitlement_id = ?", LocalDate.class, entitlementId));
    }

    /**
     * Cancels a package nobody used and reverses its charge. Again on a cancelled package changes nothing.
     *
     * @throws PackageConflictException when a session was used, or the days for cancelling are over or not set
     */
    @Transactional
    public EntitlementView cancel(long id, String reason, String userId) {
        lock(id);
        EntitlementView view = find(id);
        if (view.state() == EntitlementState.CANCELLED) {
            return view;
        }
        if (!view.cancellable()) {
            throw new PackageConflictException("The package can no longer be cancelled");
        }
        Long charge = jdbc.queryForObject("SELECT charge_id FROM treatment.package_entitlement WHERE id = ?",
            Long.class, id);
        if (charge != null) {
            charges.reverse(charge, reason, userId);
        }
        jdbc.update("UPDATE treatment.package_entitlement SET cancelled_at = ?, cancelled_by = ?, cancel_reason = ?, "
            + "lock_version = lock_version + 1 WHERE id = ?", Timestamp.from(clock.instant()), userId, reason, id);
        record("PACKAGE_CANCELLED", id, userId, Map.of());
        return find(id);
    }

    /**
     * Counts a session against a package, in the caller's transaction. For the session record (AHMS-69), after the
     * session got its final status. A completed or partial session uses the package session of its day, together with
     * the other sessions of that day; a skipped one uses none. The same session again changes nothing. No charge is
     * sent: the package was charged when it was sold.
     *
     * @return true when the session counts against the package
     * @throws PackageConflictException when the package cannot pay for the session: cancelled, used up, another
     *                                  patient's, not valid on that day, or the session used another package
     */
    @Transactional
    public boolean useSession(long entitlementId, long sessionId, String userId) {
        lock(entitlementId);
        Session session = jdbc.query("SELECT s.patient_id, s.status, treatment.session_day(s.starts_at) AS day, "
                + "u.entitlement_id FROM treatment.therapy_session s "
                + "LEFT JOIN treatment.entitlement_usage u ON u.session_id = s.id WHERE s.id = ?",
            (rs, row) -> new Session(rs.getLong("patient_id"), rs.getString("status"),
                rs.getObject("day", LocalDate.class), rs.getObject("entitlement_id", Long.class)), sessionId)
            .stream().findFirst().orElseThrow(PackageNotFoundException::new);
        if (session.status().equals("SKIPPED")) {
            return false;
        }
        if (!session.status().equals("DONE") && !session.status().equals("PARTIAL")) {
            throw new PackageConflictException("The session is not finished");
        }
        if (session.usedFrom() != null) {
            if (session.usedFrom() != entitlementId) {
                throw new PackageConflictException("The session used another package");
            }
            return true;
        }
        if (!covers(entitlementId, sessionId)) {
            throw new PackageConflictException("The package cannot be used for this session");
        }
        jdbc.update("INSERT INTO treatment.entitlement_usage (entitlement_id, session_id, created_by) "
            + "VALUES (?, ?, ?)", entitlementId, sessionId, userId);
        record("PACKAGE_SESSION_USED", entitlementId, userId, Map.of("sessionId", String.valueOf(sessionId)));
        return true;
    }

    /**
     * Whether the package can pay for the session: not cancelled, the same patient, valid on that day, and with a day
     * left. The package stays locked until the caller's transaction ends, so the answer holds for {@link #useSession}.
     */
    @Transactional
    public boolean covers(long entitlementId, long sessionId) {
        lock(entitlementId);
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT e.cancelled_at IS NULL AND e.patient_id = n.patient_id "
                + "AND treatment.session_day(n.starts_at) BETWEEN e.valid_from AND e.valid_to AND e.sessions_total > "
                + "(SELECT count(DISTINCT treatment.session_day(s.starts_at)) FROM treatment.entitlement_usage u "
                + "JOIN treatment.therapy_session s ON s.id = u.session_id WHERE u.entitlement_id = e.id "
                + "AND treatment.session_day(s.starts_at) <> treatment.session_day(n.starts_at)) "
                + "FROM treatment.package_entitlement e, treatment.therapy_session n WHERE e.id = ? AND n.id = ?",
            Boolean.class, entitlementId, sessionId));
    }

    /** Whether the patient holds a package on this day that was not cancelled, used up or not. */
    @Transactional(readOnly = true)
    public boolean holdsPackage(long patientId, LocalDate day) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM treatment.package_entitlement "
            + "WHERE patient_id = ? AND cancelled_at IS NULL AND ?::date BETWEEN valid_from AND valid_to)",
            Boolean.class, patientId, day));
    }

    private Optional<Sold> soldBy(String requestKey) {
        return jdbc.query("SELECT id, patient_id, package_id, visit_id, admission_id "
                + "FROM treatment.package_entitlement WHERE request_key = ?",
            (rs, row) -> new Sold(rs.getLong("id"), rs.getLong("patient_id"), rs.getLong("package_id"),
                rs.getObject("visit_id", Long.class), rs.getObject("admission_id", Long.class)), requestKey)
            .stream().findFirst();
    }

    private EntitlementView sameAs(Sold sold, PackageSale sale) {
        if (!sold.equals(new Sold(sold.id(), sale.patientId(), sale.packageId(), sale.visitId(),
                sale.admissionId()))) {
            throw new PackageConflictException("The request key was already used for a different sale");
        }
        return find(sold.id());
    }

    private void lock(long id) {
        if (jdbc.queryForList("SELECT id FROM treatment.package_entitlement WHERE id = ? FOR UPDATE", Long.class, id)
                .isEmpty()) {
            throw new PackageNotFoundException();
        }
    }

    private EntitlementView find(long id) {
        List<Object> args = new ArrayList<>(rowArgs());
        args.add(id);
        return views(ROWS + " WHERE e.id = ?", args).stream().findFirst().orElseThrow(PackageNotFoundException::new);
    }

    /** The values of the marks in {@link #ROWS}. */
    private List<Object> rowArgs() {
        List<Object> args = new ArrayList<>();
        args.add(NumberSequenceService.HOSPITAL_ZONE.getId());
        args.add(settings.integer(SettingKeys.LIMITS_PACKAGE_CANCEL_WINDOW).orElse(null));
        args.add(today());
        args.add(today());
        args.add(settings.integer(SettingKeys.LIMITS_PACKAGE_NEARLY_USED).orElse(NEVER_NEARLY_USED));
        return args;
    }

    private List<EntitlementView> views(String sql, List<Object> args) {
        List<Row> rows = jdbc.query(sql, (rs, i) -> new Row(rs.getLong("patient_id"), new EntitlementView(
            rs.getLong("id"), rs.getString("entitlement_no"), null, null, rs.getString("name_en"),
            rs.getString("name_si"), rs.getString("name_ta"), rs.getInt("sessions_total"), rs.getInt("used"),
            rs.getObject("valid_from", LocalDate.class), rs.getObject("valid_to", LocalDate.class),
            EntitlementState.valueOf(rs.getString("state")), rs.getObject("charge_id") != null,
            rs.getBoolean("cancellable"))), args.toArray());
        Map<Long, PatientName> names = patients.names(rows.stream().map(Row::patientId).distinct().toList());
        return rows.stream().map(row -> {
            PatientName name = names.get(row.patientId());
            EntitlementView v = row.view();
            return new EntitlementView(v.id(), v.entitlementNo(), name.pid(), name.name(), v.packageNameEn(),
                v.packageNameSi(), v.packageNameTa(), v.sessionsTotal(), v.sessionsUsed(), v.validFrom(), v.validTo(),
                v.state(), v.charged(), v.cancellable());
        }).toList();
    }

    private void recordPatientView(long patientId, String pid, String view, String userId, String ip) {
        audit.record(new AuditEvent(userId, null, ip, "PATIENT_RECORD_VIEWED", "patient", String.valueOf(patientId),
            null, null, Map.of("view", view, "pid", pid)));
    }

    private void record(String action, long id, String userId, Map<String, String> details) {
        audit.record(new AuditEvent(userId, null, null, action, ENTITY, String.valueOf(id), null, null, details));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE));
    }

    private static InvalidInputException invalid(String field, String code) {
        return new InvalidInputException(List.of(FieldIssue.of(field, code)));
    }

    private record Sold(long id, long patientId, long packageId, Long visitId, Long admissionId) {
    }

    private record Session(long patientId, String status, LocalDate day, Long usedFrom) {
    }

    /** A view whose patient number and name are still to be filled in. */
    private record Row(long patientId, EntitlementView view) {
    }
}
