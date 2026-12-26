package com.stoploss.monitor.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import com.stoploss.monitor.support.ClaimDbCleanup;

/**
 * Loads all 16 claim files from the brief, byte-for-byte and in file-name
 * order (the order the brief says they arrive), and pins what each one does.
 * The matrices prove each rule on small synthetic files; this proves the
 * rules hold on the real data, including the traps the brief planted in it.
 */
@SpringBootTest
class BriefDatasetTest {

    @Autowired ClaimFileIngestService ingestService;
    @Autowired JdbcTemplate jdbc;

    /** total, loaded, ignored, error, duplicate — per file, from a full run. */
    private record Counts(int total, int loaded, int ignored, int error, boolean duplicate) {}

    private static final Map<String, Counts> EXPECTED = new LinkedHashMap<>();
    static {
        // Every GA file ignores its TRAILER summary row.
        EXPECTED.put("GA_2026-01.csv", new Counts(222, 221, 1, 0, false));
        EXPECTED.put("GA_2026-02.csv", new Counts(224, 222, 1, 1, false)); // unknown member
        EXPECTED.put("GA_2026-03.csv", new Counts(230, 228, 1, 1, false)); // member from Group B
        EXPECTED.put("GA_2026-04.csv", new Counts(227, 226, 1, 0, false));
        EXPECTED.put("GA_2026-04_resend.csv", new Counts(227, 226, 1, 0, true)); // same bytes
        EXPECTED.put("GA_2026-05.csv", new Counts(243, 241, 1, 1, false)); // amount "N/A"
        EXPECTED.put("GA_2026-06.csv", new Counts(243, 241, 2, 0, false)); // + 101991 v1 after v2
        EXPECTED.put("GA_2026-07.csv", new Counts(247, 245, 2, 0, false)); // + 101394 v0 twice, same values
        EXPECTED.put("GA_2026-08.csv", new Counts(252, 250, 1, 1, false)); // 101410 v0 different values
        EXPECTED.put("GA_2026-09.csv", new Counts(269, 268, 1, 0, false));
        EXPECTED.put("GB_2026-04.csv", new Counts(181, 181, 0, 0, false));
        EXPECTED.put("GB_2026-05.csv", new Counts(183, 183, 0, 0, false));
        EXPECTED.put("GB_2026-06.csv", new Counts(188, 188, 0, 0, false));
        EXPECTED.put("GB_2026-07.csv", new Counts(193, 193, 0, 0, false));
        EXPECTED.put("GB_2026-08.csv", new Counts(200, 200, 0, 0, false));
        EXPECTED.put("GB_2026-09.csv", new Counts(218, 218, 0, 0, false));
    }

    private Long gaGroupId;
    private Long gbGroupId;

    @BeforeEach
    void cleanClaimTables() {
        ClaimDbCleanup.wipeClaimTables(jdbc);
        gaGroupId = jdbc.queryForObject("SELECT id FROM employer_group WHERE external_id = 'GA'", Long.class);
        gbGroupId = jdbc.queryForObject("SELECT id FROM employer_group WHERE external_id = 'GB'", Long.class);
    }

    @Test
    void allBriefFilesLoadInOrderWithExactlyThePlantedErrors() throws IOException {
        for (var e : EXPECTED.entrySet()) {
            String name = e.getKey();
            Long groupId = name.startsWith("GA_") ? gaGroupId : gbGroupId;
            IngestResult r = ingestService.ingest(groupId, name, readFixture(name), 1L);

            assertThat(new Counts(r.rowCountTotal(), r.rowCountLoaded(), r.rowCountIgnored(),
                    r.rowCountError(), r.duplicateOfPriorUpload()))
                    .as(name)
                    .isEqualTo(e.getValue());
        }

        List<String> errors = jdbc.queryForList("""
                SELECT f.filename || ' row ' || e.row_number || ': ' || e.reason
                FROM claim_row_error e JOIN claim_file f ON f.id = e.source_file_id
                ORDER BY f.filename, e.row_number
                """, String.class);
        assertThat(errors).containsExactly(
                "GA_2026-02.csv row 45: Unknown member A-0999 for group GA",
                "GA_2026-03.csv row 140: Member B-0004 belongs to group GB, not GA",
                "GA_2026-05.csv row 18: Unreadable Paid Amount 'N/A'",
                "GA_2026-08.csv row 7: Version 0 of claim 101410 already loaded with different values");

        // The conflicting row in GA_2026-08 must not overwrite what GA_2026-07 loaded.
        Long amount = jdbc.queryForObject("""
                SELECT cv.amount_cents FROM claim_version cv JOIN claim c ON c.id = cv.claim_id
                WHERE c.group_id = ? AND c.external_id = '101410' AND cv.version = 0
                """, Long.class, gaGroupId);
        assertThat(amount).isEqualTo(47_899L);
    }

    private static byte[] readFixture(String name) throws IOException {
        try (InputStream in = new ClassPathResource("fixtures/claims/" + name).getInputStream()) {
            return in.readAllBytes();
        }
    }
}
