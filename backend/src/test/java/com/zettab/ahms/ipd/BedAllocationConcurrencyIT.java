package com.zettab.ahms.ipd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Two admissions to one bed at the same moment (AHMS-73, SC14 core). */
class BedAllocationConcurrencyIT extends PostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @RepeatedTest(30)
    void twoParallelAdmissionsToOneBedLetExactlyOneThrough() throws Exception {
        long bed = IpdTestData.bedOfKind(jdbc, "PAYING");
        long doctor = IpdTestData.doctor(jdbc);
        long[] patients = {IpdTestData.patient(jdbc), IpdTestData.patient(jdbc)};
        CyclicBarrier bothAdmitted = new CyclicBarrier(patients.length);
        ExecutorService pool = Executors.newFixedThreadPool(patients.length);
        List<Object> results = new ArrayList<>();
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (long patient : patients) {
                futures.add(pool.submit(() -> {
                    try {
                        return transactions.execute(status -> {
                            long admission = IpdTestData.admission(jdbc, patient, doctor, "PAYING");
                            meet(bothAdmitted);
                            return IpdTestData.allocate(jdbc, admission, bed);
                        });
                    } catch (RuntimeException e) {
                        return e;
                    }
                }));
            }
            for (Future<Object> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(results).filteredOn(r -> r instanceof Long).hasSize(1);
        assertThat(results).filteredOn(r -> r instanceof RuntimeException e
            && e.getMessage().contains("bed_allocation_bed_no_overlap")).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ipd.bed_allocation WHERE bed_id = ?", Integer.class, bed))
            .isEqualTo(1);
    }

    @Test
    void anAllocationWaitsForAWardBeingDeactivatedAndIsThenRefused() throws Exception {
        long bed = IpdTestData.bedOfKind(jdbc, "PAYING");
        long patient = IpdTestData.patient(jdbc);
        long doctor = IpdTestData.doctor(jdbc);
        CountDownLatch deactivating = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> deactivation = pool.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.update("UPDATE ipd.ward SET active = false WHERE id = (SELECT r.ward_id FROM ipd.room r "
                    + "JOIN ipd.bed b ON b.room_id = r.id WHERE b.id = ?)", bed);
                deactivating.countDown();
                jdbc.execute("SELECT pg_sleep(1)");   // holds the change uncommitted while the allocation arrives
            }));
            assertThat(deactivating.await(10, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> transactions.execute(status -> IpdTestData.allocate(jdbc,
                IpdTestData.admission(jdbc, patient, doctor, "PAYING"), bed)))
                .hasMessageContaining("is not in use");
            deactivation.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    /** Both lock the bed before anything else, so neither waits for the other in a circle (AHMS-79). */
    @RepeatedTest(15)
    void aDischargeAndAnAdmissionToItsBedNeverDeadlock() throws Exception {
        long bed = IpdTestData.bedOfKind(jdbc, "PAYING");
        long doctor = IpdTestData.doctor(jdbc);
        long leaving = IpdTestData.admission(jdbc, IpdTestData.patient(jdbc), doctor, "PAYING");
        long allocation = IpdTestData.allocate(jdbc, leaving, bed);
        long arriving = IpdTestData.admission(jdbc, IpdTestData.patient(jdbc), doctor, "PAYING");
        CyclicBarrier together = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> discharge = pool.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.update("UPDATE ipd.admission SET status = 'DISCHARGED', discharged_at = now() WHERE id = ?",
                    leaving);
                meet(together);
                jdbc.update("UPDATE ipd.bed_allocation SET during = tstzrange(lower(during), clock_timestamp()) "
                    + "WHERE id = ?", allocation);
            }));
            Future<?> admission = pool.submit(() -> transactions.executeWithoutResult(status -> {
                meet(together);
                IpdTestData.allocate(jdbc, arriving, bed);
            }));
            discharge.get(30, TimeUnit.SECONDS);
            // Too early either way: the bed still has its patient, or is being cleaned.
            assertThatThrownBy(() -> admission.get(30, TimeUnit.SECONDS)).satisfies(e -> assertThat(e.getMessage())
                .containsAnyOf("bed_allocation_bed_no_overlap", "the bed is blocked or being cleaned"));
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT state FROM ipd.bed WHERE id = ?", String.class, bed))
            .isEqualTo("CLEANING");
    }

    private static void meet(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
