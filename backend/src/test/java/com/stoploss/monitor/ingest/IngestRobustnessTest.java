package com.stoploss.monitor.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import com.stoploss.monitor.support.ClaimDbCleanup;

/** Inputs a real TPA or spreadsheet can produce that the brief's samples don't contain. */
@SpringBootTest
class IngestRobustnessTest {

    private static final String TPA1_HEADER =
            "Claim ID,Adj Seq,Member ID,Service Date,Paid Date,Paid Amount,Status,Diagnosis Code\n";

    @Autowired ClaimFileIngestService ingestService;
    @Autowired JdbcTemplate jdbc;

    private long gaGroupId;

    @BeforeEach
    void clean() {
        ClaimDbCleanup.wipeClaimTables(jdbc);
        gaGroupId = jdbc.queryForObject("SELECT id FROM employer_group WHERE external_id = 'GA'", Long.class);
    }

    @Test
    void fileStartingWithAByteOrderMarkLoadsLikeTheSameFileWithout() throws IOException {
        byte[] plain;
        try (InputStream in = new ClassPathResource("fixtures/claims/GA_2026-09.csv").getInputStream()) {
            plain = in.readAllBytes();
        }
        ByteArrayOutputStream withBom = new ByteArrayOutputStream();
        withBom.write(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        withBom.write(plain);

        IngestResult r = ingestService.ingest(gaGroupId, "GA_2026-09_excel.csv", withBom.toByteArray(), 1L);

        // Same counts BriefDatasetTest pins for GA_2026-09 without the BOM.
        assertThat(r.rowCountLoaded()).isEqualTo(268);
        assertThat(r.rowCountError()).isZero();
    }

    @Test
    void hugeBadValueIsReportedAndTheRestOfTheFileStillLoads() {
        String huge = "X".repeat(600); // reason quotes the value; the column holds 500
        byte[] csv = (TPA1_HEADER
                + "990001,0,A-0001,03/01/2026,03/05/2026," + huge + ",PAID,Z00.00\n"
                + "990002,0,A-0001,03/01/2026,03/05/2026,10.00,PAID,Z00.00\n")
                .getBytes(StandardCharsets.UTF_8);

        IngestResult r = ingestService.ingest(gaGroupId, "GA_long.csv", csv, 1L);

        assertThat(r.rowCountError()).isEqualTo(1);
        assertThat(r.rowCountLoaded()).isEqualTo(1);
        String reason = jdbc.queryForObject("SELECT reason FROM claim_row_error", String.class);
        assertThat(reason).hasSize(500).startsWith("Unreadable Paid Amount 'XXX").endsWith("...");
    }
}
