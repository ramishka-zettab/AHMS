package com.zettab.ahms.ipd;

import static org.assertj.core.api.Assertions.assertThat;

import com.zettab.ahms.support.PostgresIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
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

    private static void meet(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
