package com.zettab.ahms.prescription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.refdata.NewRefItem;
import com.zettab.ahms.refdata.RefItemChange;
import com.zettab.ahms.refdata.RefLabels;
import com.zettab.ahms.refdata.ReferenceDataService;
import com.zettab.ahms.shared.error.InvalidInputException;
import com.zettab.ahms.shared.paging.PageQuery;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** AHMS-121: locking a prescription for dispensing and moving it on, with synthetic data only. */
class PrescriptionDispensingStateIT extends PostgresIntegrationTest {

    @Autowired
    private PrescriptionService service;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private static final String REASONS = "prescription_send_back_reason";

    @Autowired
    private ReferenceDataService referenceData;

    private long item;
    private long patient;

    private long prescription() {
        patient = PrescriptionFixtures.patient(jdbc);
        long doctor = PrescriptionFixtures.doctor(jdbc, true);
        long visit = PrescriptionFixtures.visit(jdbc, patient, doctor,
            LocalDate.now(NumberSequenceService.HOSPITAL_ZONE));
        item = PrescriptionFixtures.medicine(jdbc, false);
        return transactions.execute(status -> {
            long id = jdbc.queryForObject("INSERT INTO clinical.prescription (entry_key, rx_no, paper_no, "
                + "patient_id, visit_id, doctor_id, event_at, entered_at, entered_by, checked_at, checked_by) "
                + "VALUES (?, ?, ?, ?, ?, ?, now(), now(), '1', now(), '1') RETURNING id", Long.class,
                UUID.randomUUID(), "IT-" + PrescriptionFixtures.unique(), PrescriptionFixtures.paper(jdbc), patient,
                visit, doctor);
            jdbc.update("INSERT INTO clinical.prescription_line (prescription_id, line_no, item_id, dose, route, "
                + "days, qty, unit_code) VALUES (?, 1, ?, '1 g', 'ORAL', 5, 5, 'G')", id, item);
            return id;
        });
    }

    private String status(long id) {
        return jdbc.queryForObject("SELECT status FROM clinical.prescription WHERE id = ?", String.class, id);
    }

    private boolean queued(long id) {
        int page = 0;
        var result = service.queue(new PageQuery(page, PageQuery.MAX_SIZE));
        while (!result.items().isEmpty()) {
            if (result.items().stream().anyMatch(q -> q.id() == id)) {
                return true;
            }
            result = service.queue(new PageQuery(++page, PageQuery.MAX_SIZE));
        }
        return false;
    }

    private void markDispensed(long id, boolean complete) {
        transactions.executeWithoutResult(s -> {
            service.lockForDispensing(id);
            service.markDispensed(id, complete);
        });
    }

    @Test
    void lockingGivesThePatientAndTheLines() {
        long id = prescription();
        DispensablePrescription locked = transactions.execute(s -> service.lockForDispensing(id));
        assertThat(locked.patientId()).isEqualTo(patient);
        assertThat(locked.lines()).singleElement().satisfies(line -> {
            assertThat(line.lineNo()).isEqualTo(1);
            assertThat(line.itemId()).isEqualTo(item);
            assertThat(line.qty()).isEqualByComparingTo("5");
            assertThat(line.unit()).isEqualTo("G");
        });
    }

    @Test
    void lockingOutsideATransactionIsRefused() {
        long id = prescription();
        assertThatThrownBy(() -> service.lockForDispensing(id)).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void aPartDispensedPrescriptionStaysInTheQueueAndACompleteOneLeaves() {
        long id = prescription();
        markDispensed(id, false);
        assertThat(status(id)).isEqualTo("PART_DISPENSED");
        assertThat(queued(id)).isTrue();
        markDispensed(id, true);
        assertThat(status(id)).isEqualTo("DISPENSED");
        assertThat(queued(id)).isFalse();
        assertThatThrownBy(() -> transactions.execute(s -> service.lockForDispensing(id)))
            .isInstanceOf(PrescriptionConflictException.class);
    }

    @Test
    void aDispensedPaperNumberStillCountsAsUsedToday() {
        long id = prescription();
        markDispensed(id, true);
        String paper = jdbc.queryForObject("SELECT paper_no FROM clinical.prescription WHERE id = ?", String.class,
            id);
        assertThat(service.entryData().paperNos()).contains(paper);
    }

    @Test
    void sendingBackRecordsTheReasonAndTakesItOffTheQueue() {
        long id = prescription();
        service.sendBack(id, "UNCLEAR", "1", "127.0.0.1");
        assertThat(status(id)).isEqualTo("SENT_BACK");
        assertThat(queued(id)).isFalse();
        assertThat(jdbc.queryForObject("SELECT send_back_reason_code || ' ' || sent_back_by FROM "
            + "clinical.prescription WHERE id = ?", String.class, id)).isEqualTo("UNCLEAR 1");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit.audit_event WHERE entity = 'prescription' "
            + "AND entity_id = ? AND action = 'PRESCRIPTION_SENT_BACK'", Long.class, String.valueOf(id)))
            .isEqualTo(1);
        // The reason may be about the patient's health, so it stays out of the audit log.
        assertThat(jdbc.queryForObject("SELECT details::text FROM audit.audit_event WHERE entity = 'prescription' "
            + "AND entity_id = ? AND action = 'PRESCRIPTION_SENT_BACK'", String.class, String.valueOf(id)))
            .doesNotContain("UNCLEAR");
        // The corrected paper can be typed again once the wrong record is marked.
        service.enteredInError(id, "typed again", "1", "127.0.0.1");
        assertThat(status(id)).isEqualTo("ENTERED_IN_ERROR");
    }

    @Test
    void aRetiredReasonCannotBeUsed() {
        String code = "IT_" + PrescriptionFixtures.unique();
        referenceData.addItem(REASONS, new NewRefItem(code, new RefLabels("Retired", null, null), null), "1", "x");
        referenceData.updateItem(REASONS, code, new RefItemChange(new RefLabels("Retired", null, null), 900, false),
            "1", "x");
        long id = prescription();
        assertThatThrownBy(() -> service.sendBack(id, code, "1", "127.0.0.1"))
            .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void sendingBackNeedsAKnownReasonAndAWaitingPrescription() {
        long id = prescription();
        assertThatThrownBy(() -> service.sendBack(id, "NOPE", "1", "127.0.0.1"))
            .isInstanceOf(InvalidInputException.class);
        markDispensed(id, false);
        assertThatThrownBy(() -> service.sendBack(id, "UNCLEAR", "1", "127.0.0.1"))
            .isInstanceOf(PrescriptionConflictException.class);
    }
}
