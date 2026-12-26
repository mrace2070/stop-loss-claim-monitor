package com.stoploss.monitor.alert;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.stoploss.monitor.ingest.ClaimFileIngestService;
import com.stoploss.monitor.ingest.IngestResult;
import com.stoploss.monitor.support.ClaimDbCleanup;
import com.stoploss.monitor.support.CsvFixture;
import com.stoploss.monitor.support.CsvFixture.Row;

/**
 * Phase 5C — the full alert rule matrix from CLAUDE.md:
 * fire once per threshold · multiple thresholds in one file each fire ·
 * spend-drop-then-rise does not re-fire · laser override fires against the
 * laser's deductible, not the group's.
 *
 * <p>Seed data this class relies on (see {@code seed/policies.csv} and
 * {@code seed/lasers.csv}):
 * <ul>
 *   <li>GA 2026 policy year, group deductible $50,000.
 *   <li>Member {@code A-0001} with no laser (the group's $50k applies).
 *   <li>Member {@code A-0007} with a 2026 laser of $120,000.
 * </ul>
 */
@SpringBootTest
class AlertRuleMatrixTest {

    private static final LocalDate SERVICE_DATE = LocalDate.of(2026, 1, 15);

    @Autowired ClaimFileIngestService ingestService;
    @Autowired JdbcTemplate jdbc;

    private long gaGroupId;

    @BeforeEach
    void setUp() {
        ClaimDbCleanup.wipeClaimTables(jdbc);
        gaGroupId = jdbc.queryForObject(
                "SELECT id FROM employer_group WHERE external_id = 'GA'", Long.class);
    }

    @Test
    void fireOncePerThreshold() {
        // File 1 puts A-0001 at $30,000 → crosses 50% of $50k (= $25k), still under 75% ($37.5k).
        IngestResult first = ingestService.ingest(gaGroupId, "GA_once_1.csv",
                CsvFixture.tpaOne(List.of(row("A-0001", "CL-ONCE-A", 1, "30000.00", "PAID"))),
                1L);
        assertThat(first.firedAlerts()).extracting("threshold").containsExactly(50);

        // File 2 adds another $2,000 → still only past 50%, so AlertEvaluator finds nothing new.
        IngestResult second = ingestService.ingest(gaGroupId, "GA_once_2.csv",
                CsvFixture.tpaOne(List.of(row("A-0001", "CL-ONCE-B", 1, "2000.00", "PAID"))),
                1L);
        assertThat(second.firedAlerts()).isEmpty();

        assertThat(alertCountFor("A-0001")).isEqualTo(1);
    }

    @Test
    void multipleThresholdsInOneFileEachFire() throws IOException {
        // Moved from ClaimFileIngestServiceTest — the real GA_alert_smoke.csv
        // fixture puts $50,000 on A-0001 in one upload, crossing 50/75/100.
        byte[] bytes = readFixture("GA_alert_smoke.csv");

        IngestResult result = ingestService.ingest(gaGroupId, "GA_alert_smoke.csv", bytes, 1L);

        assertThat(result.firedAlerts()).hasSize(3);
        assertThat(result.firedAlerts()).extracting("threshold").containsExactly(50, 75, 100);
        assertThat(result.firedAlerts()).allMatch(a -> "A-0001".equals(a.memberExternalId()));
        assertThat(alertCountFor("A-0001")).isEqualTo(3);
    }

    @Test
    void dropThenRiseDoesNotRefire() {
        // 1. A-0001 spends $30,000 → crosses 50%.
        IngestResult up = ingestService.ingest(gaGroupId, "GA_drop_1.csv",
                CsvFixture.tpaOne(List.of(row("A-0001", "CL-DROP", 1, "30000.00", "PAID"))),
                1L);
        assertThat(up.firedAlerts()).extracting("threshold").containsExactly(50);

        // 2. v2 reversal of the same claim takes effective spend to $0.
        ingestService.ingest(gaGroupId, "GA_drop_2.csv",
                CsvFixture.tpaOne(List.of(row("A-0001", "CL-DROP", 2, "30000.00", "REVERSED"))),
                1L);

        // 3. A fresh claim pushes A-0001 back above 50% — the row is still in `alert`, so no re-fire.
        IngestResult rise = ingestService.ingest(gaGroupId, "GA_drop_3.csv",
                CsvFixture.tpaOne(List.of(row("A-0001", "CL-RISE", 1, "30000.00", "PAID"))),
                1L);
        assertThat(rise.firedAlerts()).isEmpty();

        assertThat(alertCountFor("A-0001")).isEqualTo(1);
    }

    @Test
    void laserOverrideFiresAtLaserDeductible() {
        // A-0007 has a laser of $120,000 for GA 2026 (group ded is $50k).
        // Spending $60,000 crosses 50% of the LASER ($60k) exactly — fires once.
        // Against the group's $50k it would be 120% and fire 50/75/100 — three rows.
        IngestResult result = ingestService.ingest(gaGroupId, "GA_laser.csv",
                CsvFixture.tpaOne(List.of(row("A-0007", "CL-LASER", 1, "60000.00", "PAID"))),
                1L);

        assertThat(result.firedAlerts()).extracting("threshold").containsExactly(50);
        assertThat(alertCountFor("A-0007")).isEqualTo(1);
    }

    // ---------- helpers ----------

    @Test
    void concurrentUploadsStillFireTheThresholdTheyCrossTogether() throws Exception {
        // Upload A ($15k) runs inside an outer tx that stays open while upload B ($15k) starts.
        // Without the per-group lock, B sums spend without A's uncommitted rows and neither
        // reaches 50% of $50k. With it, B waits for A's commit and sees $30k.
        var tx = new TransactionTemplate(txManager);
        var aLoaded = new java.util.concurrent.CountDownLatch(1);
        var releaseA = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> tx.executeWithoutResult(s -> {
                ingestService.ingest(gaGroupId, "GA_race_a.csv",
                        CsvFixture.tpaOne(List.of(row("A-0001", "CL-RACE-A", 1, "15000.00", "PAID"))), 1L);
                aLoaded.countDown();
                try {
                    releaseA.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(aLoaded.await(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var b = pool.submit(() -> ingestService.ingest(gaGroupId, "GA_race_b.csv",
                    CsvFixture.tpaOne(List.of(row("A-0001", "CL-RACE-B", 1, "15000.00", "PAID"))), 1L));
            Thread.sleep(500); // give B time to finish if nothing blocks it
            releaseA.countDown();
            a.get(30, java.util.concurrent.TimeUnit.SECONDS);
            b.get(30, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            releaseA.countDown();
            pool.shutdownNow();
        }
        assertThat(alertCountFor("A-0001")).isEqualTo(1);
    }

    @Autowired PlatformTransactionManager txManager;

    private static Row row(String memberId, String claimId, int version, String amount, String status) {
        return new Row(claimId, version, memberId, SERVICE_DATE, SERVICE_DATE, amount, status);
    }

    private int alertCountFor(String memberExternalId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM alert a JOIN member m ON m.id = a.member_id"
                        + " WHERE m.external_id = ?",
                Integer.class, memberExternalId);
    }

    private static byte[] readFixture(String name) throws IOException {
        try (InputStream in = new ClassPathResource("fixtures/claims/" + name).getInputStream()) {
            return in.readAllBytes();
        }
    }
}
