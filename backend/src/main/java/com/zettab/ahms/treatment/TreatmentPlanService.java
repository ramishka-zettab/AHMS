package com.zettab.ahms.treatment;

import com.zettab.ahms.audit.AuditEvent;
import com.zettab.ahms.audit.AuditService;
import com.zettab.ahms.ipd.AdmissionService;
import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.patient.PatientBrief;
import com.zettab.ahms.patient.PatientRecordService;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Treatment plans (AHMS-61), typed by staff from the doctor's paper (Q18): the system records a plan, it never proposes
 * one. A change adds a version; earlier versions stay as they were.
 */
@Service
public class TreatmentPlanService {

    private final JdbcTemplate jdbc;
    private final TherapyService therapies;
    private final EntitlementService entitlements;
    private final PatientRecordService patients;
    private final AdmissionService admissions;
    private final AuditService audit;
    private final Clock clock;

    TreatmentPlanService(JdbcTemplate jdbc, TherapyService therapies, EntitlementService entitlements,
            PatientRecordService patients, AdmissionService admissions, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.therapies = therapies;
        this.entitlements = entitlements;
        this.patients = patients;
        this.admissions = admissions;
        this.audit = audit;
        this.clock = clock;
    }

    /** The patient with exactly this number, their plans, and what a plan can use. */
    @Transactional
    public PlanLookup lookup(String pid, String userId, String ip) {
        long patient = patients.idOfPid(pid.strip()).orElseThrow(PlanNotFoundException::new);
        PatientBrief found = patients.briefs(List.of(patient)).get(patient);
        audit.record(new AuditEvent(userId, null, ip, "PATIENT_RECORD_VIEWED", "patient", String.valueOf(patient),
            null, null, Map.of("view", "treatment-plans", "pid", found.pid())));
        return new PlanLookup(found.pid(), found.name(), found.sexCode(),
            openAdmission(patient).map(AdmissionService.Admission::admissionNo).orElse(null),
            entitlements.ofPatient(patient).stream().filter(e -> e.state() != EntitlementState.CANCELLED)
                .map(e -> new PlanLookup.Package(e.id(), e.entitlementNo(), e.packageNameEn(), e.packageNameSi(),
                    e.packageNameTa(), e.sessionsTotal(), e.sessionsUsed(), e.validFrom(), e.validTo())).toList(),
            therapies.list().stream().filter(TherapyView::active)
                .map(t -> new PlanLookup.Therapy(t.id(), t.nameEn(), t.nameSi(), t.nameTa(), t.durationMinutes(),
                    t.roomType(), t.staffCount())).toList(),
            jdbc.queryForList("SELECT id FROM treatment.treatment_plan WHERE patient_id = ? ORDER BY id DESC",
                Long.class, patient).stream().map(this::view).toList());
    }

    /**
     * Makes a plan, with its first version. The same request again returns the plan already made.
     *
     * @throws PlanConflictException when the request key already made another plan
     */
    @Transactional
    public PlanView create(PlanCreateRequest request, String userId) {
        long patient = patients.idOfPid(request.pid().strip())
            .filter(id -> patients.activeDefaultType(id).isPresent())
            .orElseThrow(() -> new InvalidInputException(List.of(FieldIssue.of("pid", "Unknown"))));
        Optional<Long> earlier = madeBy(request.requestKey());
        if (earlier.isPresent()) {
            return sameAs(earlier.get(), patient, request.plan());
        }
        check(request.plan(), patient, null);
        List<Long> inserted = jdbc.queryForList("INSERT INTO treatment.treatment_plan (patient_id, admission_id, "
                + "request_key, created_by) VALUES (?, ?, ?, ?) ON CONFLICT (request_key) DO NOTHING RETURNING id",
            Long.class, patient, openAdmission(patient).map(AdmissionService.Admission::id).orElse(null),
            request.requestKey(), userId);
        if (inserted.isEmpty()) {
            // The same request was running at the same moment and committed first.
            return sameAs(madeBy(request.requestKey()).orElseThrow(), patient, request.plan());
        }
        long id = inserted.get(0);
        addVersion(id, 1, request.plan(), userId);
        record("TREATMENT_PLAN_CREATED", id, userId, Map.of());
        return view(id);
    }

    /** @throws PlanConflictException when the plan has a newer version than the one being changed */
    @Transactional
    public PlanView change(long id, PlanChangeRequest request, String userId) {
        long patient = jdbc.queryForList("SELECT patient_id FROM treatment.treatment_plan WHERE id = ? FOR UPDATE",
            Long.class, id).stream().findFirst().orElseThrow(PlanNotFoundException::new);
        PlanView.Version current = versions(id).get(0);
        if (current.version() != request.version()) {
            throw new PlanConflictException("The plan was changed by someone else");
        }
        check(request.plan(), patient, current);
        int next = current.version() + 1;
        addVersion(id, next, request.plan(), userId);
        record("TREATMENT_PLAN_CHANGED", id, userId, Map.of("version", String.valueOf(next)));
        return view(id);
    }

    /** @param current the version being changed: what it already has stays allowed after it was retired */
    private void check(PlanDetails plan, long patient, PlanView.Version current) {
        List<FieldIssue> issues = new ArrayList<>();
        Set<Long> known = therapies.list().stream().filter(TherapyView::active).map(TherapyView::id)
            .collect(Collectors.toCollection(HashSet::new));
        if (current != null) {
            current.lines().forEach(line -> known.add(line.therapyId()));
        }
        boolean keptStart = current != null && plan.startDate().equals(current.startDate());
        if (!keptStart && Math.abs(ChronoUnit.DAYS.between(today(), plan.startDate())) > PlanDetails.MAX_DAYS) {
            issues.add(FieldIssue.of("plan.startDate", "StartTooFar"));
        }
        for (int i = 0; i < plan.lines().size(); i++) {
            PlanDetails.Line line = plan.lines().get(i);
            if (!known.contains(line.therapyId())) {
                issues.add(FieldIssue.of("plan.lines[" + i + "].therapyId", "Unknown"));
            }
            if (line.toDay() < line.fromDay()) {
                issues.add(FieldIssue.of("plan.lines[" + i + "].toDay", "DayOrder"));
            }
        }
        Long wanted = plan.entitlementId();
        boolean kept = current != null && wanted != null && wanted.equals(current.entitlementId());
        if (wanted != null && !kept && entitlements.ofPatient(patient).stream()
                .noneMatch(e -> e.id() == wanted && e.state() != EntitlementState.CANCELLED)) {
            issues.add(FieldIssue.of("plan.entitlementId", "Unknown"));
        }
        if (!issues.isEmpty()) {
            throw new InvalidInputException(issues);
        }
    }

    private void addVersion(long plan, int version, PlanDetails details, String userId) {
        jdbc.update("INSERT INTO treatment.treatment_plan_version (plan_id, version, start_date, entitlement_id, "
            + "created_by) VALUES (?, ?, ?, ?, ?)", plan, version, details.startDate(), details.entitlementId(),
            userId);
        for (PlanDetails.Line line : details.lines()) {
            jdbc.update("INSERT INTO treatment.treatment_plan_line (plan_id, version, therapy_id, from_day, to_day, "
                + "frequency, start_time) VALUES (?, ?, ?, ?, ?, ?, ?)", plan, version, line.therapyId(),
                line.fromDay(), line.toDay(), line.frequency().name(), line.time());
        }
    }

    private Optional<Long> madeBy(String requestKey) {
        return jdbc.queryForList("SELECT id FROM treatment.treatment_plan WHERE request_key = ?", Long.class,
            requestKey).stream().findFirst();
    }

    private PlanView sameAs(long plan, long patient, PlanDetails wanted) {
        List<PlanView.Version> versions = versions(plan);
        if (patientOf(plan) != patient || !details(versions.get(versions.size() - 1)).equals(wanted)) {
            throw new PlanConflictException("The request key was already used for a different plan");
        }
        return view(plan);
    }

    private PlanView view(long plan) {
        long patient = patientOf(plan);
        Long admission = jdbc.queryForObject("SELECT admission_id FROM treatment.treatment_plan WHERE id = ?",
            Long.class, plan);
        List<PlanView.Version> versions = versions(plan);
        PlanView.Version current = versions.get(0);
        PlanComparison.Cover cover = entitlements.ofPatient(patient).stream()
            .filter(e -> current.entitlementId() != null && e.id() == current.entitlementId())
            .filter(e -> e.state() != EntitlementState.CANCELLED).findFirst()
            .map(e -> new PlanComparison.Cover(e.validFrom(), e.validTo(), e.sessionsTotal(),
                entitlements.usedDays(e.id()), plannedElsewhere(e.id(), plan))).orElse(null);
        return new PlanView(plan, admission == null ? null : admissions.of(patient).stream()
            .filter(a -> a.id() == admission).map(AdmissionService.Admission::admissionNo).findFirst().orElse(null),
            versions, PlanComparison.of(details(current), cover, today()));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NumberSequenceService.HOSPITAL_ZONE));
    }

    /** The therapy days of the other plans that use the same package, as they are in force. */
    private Set<LocalDate> plannedElsewhere(long entitlement, long plan) {
        return jdbc.queryForList("SELECT v.plan_id FROM treatment.treatment_plan_version v WHERE v.entitlement_id = ? "
                + "AND v.plan_id <> ? AND v.version = (SELECT max(n.version) FROM treatment.treatment_plan_version n "
                + "WHERE n.plan_id = v.plan_id)", Long.class, entitlement, plan).stream()
            .flatMap(other -> PlanComparison.therapyDays(details(versions(other).get(0))).stream())
            .collect(Collectors.toSet());
    }

    private long patientOf(long plan) {
        return jdbc.queryForObject("SELECT patient_id FROM treatment.treatment_plan WHERE id = ?", Long.class, plan);
    }

    private List<PlanView.Version> versions(long plan) {
        Map<Integer, List<PlanView.Line>> lines = jdbc.query("SELECT l.version, l.id, l.therapy_id, t.name_en, "
                + "t.name_si, t.name_ta, l.from_day, l.to_day, l.frequency, l.start_time "
                + "FROM treatment.treatment_plan_line l JOIN treatment.therapy t ON t.id = l.therapy_id "
                + "WHERE l.plan_id = ? ORDER BY l.id",
            (rs, row) -> Map.entry(rs.getInt("version"), new PlanView.Line(rs.getLong("id"),
                rs.getLong("therapy_id"), rs.getString("name_en"), rs.getString("name_si"), rs.getString("name_ta"),
                rs.getInt("from_day"), rs.getInt("to_day"), PlanFrequency.valueOf(rs.getString("frequency")),
                rs.getObject("start_time", LocalTime.class))), plan).stream()
            .collect(Collectors.groupingBy(Map.Entry::getKey,
                Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
        return jdbc.query("SELECT version, start_date, entitlement_id, created_at FROM treatment.treatment_plan_version "
                + "WHERE plan_id = ? ORDER BY version DESC",
            (rs, row) -> new PlanView.Version(rs.getInt("version"), rs.getObject("start_date", LocalDate.class),
                rs.getObject("entitlement_id", Long.class), rs.getTimestamp("created_at").toInstant(),
                lines.getOrDefault(rs.getInt("version"), List.of())), plan);
    }

    private static PlanDetails details(PlanView.Version version) {
        return new PlanDetails(version.startDate(), version.entitlementId(), version.lines().stream()
            .map(l -> new PlanDetails.Line(l.therapyId(), l.fromDay(), l.toDay(), l.frequency(), l.time())).toList());
    }

    private Optional<AdmissionService.Admission> openAdmission(long patient) {
        return admissions.of(patient).stream().filter(AdmissionService.Admission::open).findFirst();
    }

    private void record(String action, long id, String userId, Map<String, String> details) {
        audit.record(new AuditEvent(userId, null, null, action, "treatment_plan", String.valueOf(id), null, null,
            details));
    }
}
