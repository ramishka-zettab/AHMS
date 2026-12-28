package com.zettab.ahms.opd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.numbering.NumberSequenceService;
import com.zettab.ahms.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/** AHMS-89: tokens, the order patients are called in, call next, the ticket and the waiting-room display. */
@Import(QueueServiceIT.Time.class)
class QueueServiceIT extends PostgresIntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Time {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    @Autowired
    QueueService queue;

    @Autowired
    MutableClock clock;

    @Autowired
    NumberSequenceService numbers;

    @Autowired
    JdbcTemplate jdbc;

    private final LocalDate day = LocalDate.now(NumberSequenceService.HOSPITAL_ZONE);
    private String actor;
    private long doctor;

    @BeforeEach
    void setUp() {
        at("09:00");
        actor = String.valueOf(OpdFixtures.user(jdbc));
        doctor = OpdFixtures.doctor(jdbc, true);
    }

    /** Token numbers are unique per day, and the midnight test restarts the counter, so tokens do not stay. */
    @AfterEach
    void removeTokens() {
        jdbc.update("DELETE FROM opd.queue_token WHERE doctor_id = ?", doctor);
    }

    private Instant instant(LocalDate date, String time) {
        return date.atTime(LocalTime.parse(time)).atZone(NumberSequenceService.HOSPITAL_ZONE).toInstant();
    }

    private void at(String time) {
        clock.set(instant(day, time));
    }

    private long patient() {
        return OpdFixtures.patient(jdbc, "NON_PAYING", "ACTIVE");
    }

    private long appointment(String time) {
        return jdbc.queryForObject("INSERT INTO opd.appointment (patient_id, doctor_id, starts_at, created_by) "
            + "VALUES (?, ?, ?, 'it') RETURNING id", Long.class, patient(), doctor,
            Timestamp.from(instant(day, time)));
    }

    private QueueTicket walkIn() {
        return queue.walkIn(patient(), doctor, null, null, actor);
    }

    private QueueRoom room() {
        return queue.board().rooms().stream().filter(r -> r.doctorId() == doctor).findFirst().orElseThrow();
    }

    /** Calls next until nobody is left, returning the tokens in the order they were called. */
    private List<String> callAll() {
        List<String> called = new java.util.ArrayList<>();
        Long current = null;
        while (true) {
            QueueRoom room = queue.callNext(doctor, current, actor);
            if (room.current() == null) {
                return called;
            }
            current = room.current().tokenId();
            called.add(room.current().tokenNo());
        }
    }

    @Test
    void walkInsGetWTokensAndCheckInsGetATokens() {
        assertThat(walkIn().tokenNo()).matches("W-\\d{3,}");
        assertThat(queue.checkIn(appointment("10:00"), actor).tokenNo()).matches("A-\\d{3,}");
    }

    @Test
    void tokenNumbersStartAgainAfterMidnight() {
        // Straight from the number service, so no visit is created on a date that may fall in another year.
        // Starts after the date the counter is on, so it also passes on a database an earlier run has used.
        LocalDate evening = jdbc.queryForObject("SELECT greatest(last_reset, ?) FROM core.number_sequence "
            + "WHERE doc_type = 'WALKIN_TOKEN'", LocalDate.class, day).plusDays(1);
        clock.set(instant(evening, "23:59"));
        numbers.next("WALKIN_TOKEN");
        assertThat(numbers.next("WALKIN_TOKEN")).isEqualTo("W-002");
        clock.set(instant(evening.plusDays(1), "00:01"));

        assertThat(numbers.next("WALKIN_TOKEN")).isEqualTo("W-001");
    }

    @Test
    void aDueBookingGoesFirstThenArrivalOrder() {
        at("09:00");
        QueueTicket first = walkIn();
        at("09:05");
        QueueTicket early = queue.checkIn(appointment("11:00"), actor);   // not due yet: arrival order
        at("09:10");
        QueueTicket booked = queue.checkIn(appointment("09:10"), actor);  // due
        at("09:12");
        QueueTicket last = walkIn();

        assertThat(callAll()).containsExactly(booked.tokenNo(), first.tokenNo(), early.tokenNo(), last.tokenNo());
    }

    @Test
    void aBookingFifteenMinutesLateLosesItsPlace() {
        at("09:00");
        QueueTicket first = walkIn();
        at("09:14");
        QueueTicket almost = queue.checkIn(appointment("09:00"), actor);
        at("09:15");
        QueueTicket late = queue.checkIn(appointment("09:00"), actor);

        assertThat(room().waiting()).extracting(QueueEntry::tokenNo)
            .containsExactly(almost.tokenNo(), first.tokenNo(), late.tokenNo());
        assertThat(room().waiting()).extracting(QueueEntry::late).containsExactly(false, false, true);
    }

    @Test
    void callNextFinishesTheCurrentPatientAndLeavesTheVisitToBeCompleted() {
        QueueTicket first = walkIn();
        walkIn();
        QueueRoom called = queue.callNext(doctor, null, actor);
        queue.callNext(doctor, called.current().tokenId(), actor);

        assertThat(jdbc.queryForList("SELECT t.status || ':' || v.status FROM opd.queue_token t "
            + "JOIN opd.visit v ON v.id = t.visit_id WHERE t.doctor_id = ? ORDER BY t.id", String.class, doctor))
            .containsExactly("SEEN:IN_CONSULTATION", "CALLED:IN_CONSULTATION");
        assertThat(first.tokenNo()).startsWith("W-");
    }

    @Test
    void aSecondClickOnCallNextSkipsNobody() {
        walkIn();
        walkIn();
        walkIn();
        queue.callNext(doctor, null, actor);

        assertThatThrownBy(() -> queue.callNext(doctor, null, actor)).isInstanceOf(VisitConflictException.class);
        assertThat(room().waiting()).hasSize(2);
    }

    @Test
    void twoCallersAtOnceCallOnlyOnePatient() throws Exception {
        walkIn();
        walkIn();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Callable<QueueRoom> call = () -> {
                start.await();
                return queue.callNext(doctor, null, actor);
            };
            List<Future<QueueRoom>> results = List.of(pool.submit(call), pool.submit(call));
            start.countDown();
            List<Throwable> refused = new java.util.ArrayList<>();
            for (Future<QueueRoom> result : results) {
                try {
                    result.get();
                } catch (ExecutionException e) {
                    refused.add(e.getCause());
                }
            }

            assertThat(refused).singleElement().isInstanceOf(VisitConflictException.class);
            assertThat(room().waiting()).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theBoardListsBookedPatientsUntilTheyCheckIn() {
        long appointment = appointment("10:00");
        assertThat(queue.board().booked()).extracting(BookedEntry::appointmentId).contains(appointment);

        queue.checkIn(appointment, actor);

        assertThat(queue.board().booked()).extracting(BookedEntry::appointmentId).doesNotContain(appointment);
        assertThat(room().waiting()).extracting(QueueEntry::patientName).containsExactly("Visit Test");
    }

    @Test
    void theDisplayShowsTheCurrentTokenAndTheNextThreeOnly() {
        List<String> tokens = List.of(walkIn().tokenNo(), walkIn().tokenNo(), walkIn().tokenNo(), walkIn().tokenNo(),
            walkIn().tokenNo());
        queue.callNext(doctor, null, actor);

        DisplayRoom shown = queue.display().stream().filter(r -> r.doctorId() == doctor).findFirst().orElseThrow();

        assertThat(shown.current()).isEqualTo(tokens.get(0));
        assertThat(shown.next()).containsExactlyElementsOf(tokens.subList(1, 4));
    }

    @Test
    void theTicketCanBeReadAgain() {
        QueueTicket issued = walkIn();

        assertThat(queue.ticket(issued.tokenId())).isEqualTo(issued);
        assertThatThrownBy(() -> queue.ticket(-1)).isInstanceOf(VisitNotFoundException.class);
    }

    @Test
    void issuingAndCallingAreAudited() {
        walkIn();
        QueueRoom called = queue.callNext(doctor, null, actor);
        queue.callNext(doctor, called.current().tokenId(), actor);

        assertThat(jdbc.queryForList("SELECT action FROM audit.audit_event WHERE user_id = ? "
            + "AND entity = 'queue_token' ORDER BY id", String.class, actor))
            .containsExactly("QUEUE_TOKEN_ISSUED", "QUEUE_CALLED", "QUEUE_SEEN");
    }
}
