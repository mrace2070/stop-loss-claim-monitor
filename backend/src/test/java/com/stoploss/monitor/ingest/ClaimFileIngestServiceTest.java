package com.stoploss.monitor.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Phase 3 smoke test: proves the ingest pipeline works end-to-end against the
 * real compose Postgres with the real CSV layouts from the brief.
 *
 * <p>shortcut: happy-path + re-upload only. Phase 5 adds the exhaustive matrix
 * (older-version ignored, same-version-different-values error, void → $0,
 * unknown member → error). The same fixtures under
 * {@code src/test/resources/fixtures/claims/} are reused there.
 */
@SpringBootTest
class ClaimFileIngestServiceTest {

    @Autowired ClaimFileIngestService ingestService;
    @Autowired JdbcTemplate jdbc;

    private Long gaGroupId;
    private Long gbGroupId;

    @BeforeEach
    void cleanClaimTables() {
        jdbc.update("DELETE FROM alert");
        jdbc.update("DELETE FROM claim_row_error");
        jdbc.update("DELETE FROM claim_version");
        jdbc.update("DELETE FROM claim");
        jdbc.update("DELETE FROM claim_file");
        gaGroupId = jdbc.queryForObject("SELECT id FROM employer_group WHERE external_id = 'GA'", Long.class);
        gbGroupId = jdbc.queryForObject("SELECT id FROM employer_group WHERE external_id = 'GB'", Long.class);
    }

    @Test
    void ingestsGaFileThenReuploadIsNoOp() throws IOException {
        byte[] bytes = readFixture("GA_2026-01.csv");

        IngestResult first = ingestService.ingest(gaGroupId, "GA_2026-01.csv", bytes, /*userId*/ 1L);

        assertThat(first.duplicateOfPriorUpload()).isFalse();
        assertThat(first.rowCountTotal()).isGreaterThan(200);
        assertThat(first.rowCountLoaded()).isGreaterThan(200);
        assertThat(first.rowCountIgnored()).isGreaterThanOrEqualTo(1); // at least the TRAILER row
        assertThat(first.rowCountError()).isZero();
        assertThat(first.rowCountTotal())
                .isEqualTo(first.rowCountLoaded() + first.rowCountIgnored() + first.rowCountError());

        int versionRowsAfterFirst = jdbc.queryForObject(
                "SELECT COUNT(*) FROM claim_version", Integer.class);
        assertThat(versionRowsAfterFirst).isEqualTo(first.rowCountLoaded());

        IngestResult second = ingestService.ingest(gaGroupId, "GA_2026-01.csv", bytes, 1L);

        assertThat(second.duplicateOfPriorUpload()).isTrue();
        assertThat(second.fileId()).isEqualTo(first.fileId());

        int versionRowsAfterSecond = jdbc.queryForObject(
                "SELECT COUNT(*) FROM claim_version", Integer.class);
        assertThat(versionRowsAfterSecond)
                .as("re-upload must not add any claim_version rows")
                .isEqualTo(versionRowsAfterFirst);
    }

    @Test
    void ingestsGbFileWithTpaTwoLayout() throws IOException {
        byte[] bytes = readFixture("GB_2026-04.csv");

        IngestResult result = ingestService.ingest(gbGroupId, "GB_2026-04.csv", bytes, 1L);

        assertThat(result.duplicateOfPriorUpload()).isFalse();
        assertThat(result.rowCountLoaded()).isGreaterThan(100);
        assertThat(result.rowCountError()).isZero();
        assertThat(result.rowCountTotal())
                .isEqualTo(result.rowCountLoaded() + result.rowCountIgnored() + result.rowCountError());
    }

    private static byte[] readFixture(String name) throws IOException {
        try (InputStream in = new ClassPathResource("fixtures/claims/" + name).getInputStream()) {
            return in.readAllBytes();
        }
    }

    // Silence a warning on unused import on some JDKs.
    @SuppressWarnings("unused")
    private static String asString(byte[] b) { return new String(b, StandardCharsets.UTF_8); }
}
