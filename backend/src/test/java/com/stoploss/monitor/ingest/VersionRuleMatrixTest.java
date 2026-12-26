package com.stoploss.monitor.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.stoploss.monitor.support.ClaimDbCleanup;
import com.stoploss.monitor.support.CsvFixture;
import com.stoploss.monitor.support.CsvFixture.Row;

/**
 * Phase 5B — the full versioning rule matrix from CLAUDE.md:
 * newer wins · older ignored · same-version same-values no-op ·
 * same-version different-values error · reversed → $0.
 *
 * <p>Fixtures are built in-memory by {@link CsvFixture} so each rule reads as
 * a self-contained scenario next to its assertion; the on-disk fixtures under
 * {@code src/test/resources/fixtures/claims/} stay reserved for the full-file
 * happy-path smoke tests.
 */
@SpringBootTest
class VersionRuleMatrixTest {

    private static final String MEMBER = "A-0001";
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
    void newerVersionReplacesOlder() {
        ingest("GA_v1.csv", row("CL-NEWER", 1, "1000.00", "PAID"));
        ingest("GA_v2.csv", row("CL-NEWER", 2, "2500.00", "PAID"));

        long latestAmount = latestVersionAmountCents("CL-NEWER");
        int versionRows = versionCount("CL-NEWER");

        assertThat(versionRows).isEqualTo(2);
        assertThat(latestAmount).isEqualTo(250_000L);
    }

    @Test
    void olderVersionIsIgnored() {
        IngestResult v2 = ingest("GA_v2first.csv", row("CL-OLDER", 2, "2500.00", "PAID"));
        IngestResult v1 = ingest("GA_v1second.csv", row("CL-OLDER", 1, "1000.00", "PAID"));

        long latestAmount = latestVersionAmountCents("CL-OLDER");

        // Rule 5: older than one already loaded → ignore (not error).
        assertThat(v1.rowCountError()).isZero();
        assertThat(v1.rowCountIgnored()).isEqualTo(1);
        assertThat(v2.rowCountLoaded()).isEqualTo(1);

        assertThat(versionCount("CL-OLDER")).isEqualTo(1); // only v2 lands; v1 is ignored, not stored
        assertThat(latestAmount).isEqualTo(250_000L);

        int rowErrors = jdbc.queryForObject(
                "SELECT COUNT(*) FROM claim_row_error", Integer.class);
        assertThat(rowErrors).isZero();
    }

    @Test
    void sameVersionSameValuesIsNoOp() {
        ingest("GA_samesame_a.csv", row("CL-SAMESAME", 1, "1000.00", "PAID"));
        // Second file re-sends the same row plus a decoy so the file bytes differ
        // (otherwise the file-level content-hash short-circuits before the per-row
        // rule we're probing can run).
        IngestResult second = ingestService.ingest(gaGroupId, "GA_samesame_b.csv",
                CsvFixture.tpaOne(List.of(
                        row("CL-SAMESAME", 1, "1000.00", "PAID"),
                        row("CL-DECOY", 1, "100.00", "PAID"))),
                1L);

        assertThat(second.duplicateOfPriorUpload()).isFalse();
        assertThat(second.rowCountError()).isZero();
        assertThat(second.rowCountIgnored()).isEqualTo(1); // the dup row, by row-hash
        assertThat(second.rowCountLoaded()).isEqualTo(1);  // the decoy
        assertThat(versionCount("CL-SAMESAME")).isEqualTo(1);
    }

    @Test
    void sameVersionDifferentValuesIsError() {
        ingest("GA_samediff_a.csv", row("CL-SAMEDIFF", 1, "1000.00", "PAID"));
        IngestResult second = ingest("GA_samediff_b.csv", row("CL-SAMEDIFF", 1, "1500.00", "PAID"));

        assertThat(second.rowCountError()).isEqualTo(1);
        assertThat(versionCount("CL-SAMEDIFF")).isEqualTo(1);

        String reason = jdbc.queryForObject(
                "SELECT reason FROM claim_row_error ORDER BY id DESC LIMIT 1", String.class);
        assertThat(reason).containsIgnoringCase("version");
    }

    @Test
    void reversedVersionCountsAsZero() {
        ingest("GA_rev_v1.csv", row("CL-REV", 1, "5000.00", "PAID"));
        ingest("GA_rev_v2.csv", row("CL-REV", 2, "5000.00", "REVERSED"));

        assertThat(versionCount("CL-REV")).isEqualTo(2);

        Boolean isVoidAtLatest = jdbc.queryForObject(
                "SELECT cv.is_void FROM claim_version cv JOIN claim c ON c.id = cv.claim_id"
                        + " WHERE c.group_id = ? AND c.external_id = ?"
                        + " AND cv.version = (SELECT MAX(version) FROM claim_version WHERE claim_id = c.id)",
                Boolean.class, gaGroupId, "CL-REV");
        long latestEffective = jdbc.queryForObject(
                "SELECT cv.amount_cents FROM claim_version cv JOIN claim c ON c.id = cv.claim_id"
                        + " WHERE c.group_id = ? AND c.external_id = ?"
                        + " AND cv.version = (SELECT MAX(version) FROM claim_version WHERE claim_id = c.id)",
                Long.class, gaGroupId, "CL-REV");

        assertThat(isVoidAtLatest).isTrue();
        // Parser normalises a REVERSED version to amount 0 regardless of the row's own number.
        assertThat(latestEffective).isZero();
    }

    // ---------- helpers ----------

    private IngestResult ingest(String filename, Row r) {
        return ingestService.ingest(gaGroupId, filename, CsvFixture.tpaOne(List.of(r)), 1L);
    }

    private static Row row(String claimId, int version, String amount, String status) {
        return new Row(claimId, version, MEMBER, SERVICE_DATE, SERVICE_DATE, amount, status);
    }

    private int versionCount(String claimExternalId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM claim_version cv JOIN claim c ON c.id = cv.claim_id"
                        + " WHERE c.group_id = ? AND c.external_id = ?",
                Integer.class, gaGroupId, claimExternalId);
    }

    private long latestVersionAmountCents(String claimExternalId) {
        return jdbc.queryForObject(
                "SELECT cv.amount_cents FROM claim_version cv JOIN claim c ON c.id = cv.claim_id"
                        + " WHERE c.group_id = ? AND c.external_id = ?"
                        + " AND cv.version = (SELECT MAX(version) FROM claim_version WHERE claim_id = c.id)",
                Long.class, gaGroupId, claimExternalId);
    }
}
