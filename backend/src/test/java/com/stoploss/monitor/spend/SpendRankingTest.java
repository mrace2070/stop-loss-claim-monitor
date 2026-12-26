package com.stoploss.monitor.spend;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.stoploss.monitor.ingest.ClaimFileIngestService;
import com.stoploss.monitor.security.AppUserPrincipal;
import com.stoploss.monitor.support.ClaimDbCleanup;
import com.stoploss.monitor.support.CsvFixture;
import com.stoploss.monitor.user.UserRole;

/** The analyst's spend list ranks members by how close they are to their own deductible. */
@SpringBootTest
class SpendRankingTest {

    @Autowired ClaimFileIngestService ingestService;
    @Autowired SpendService spendService;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        ClaimDbCleanup.wipeClaimTables(jdbc);
    }

    @Test
    void rankedByPercentOfDeductibleNotByDollars() {
        long ga = jdbc.queryForObject("SELECT id FROM employer_group WHERE external_id = 'GA'", Long.class);
        long py2026 = jdbc.queryForObject(
                "SELECT id FROM policy_year WHERE group_id = ? AND start_date = DATE '2026-01-01'",
                Long.class, ga);
        LocalDate dos = LocalDate.of(2026, 3, 1);

        // A-0007 has a $120k laser: $60k is 50%. A-0001 is on the group's $50k: $40k is 80%.
        ingestService.ingest(ga, "GA_rank.csv", CsvFixture.tpaOne(List.of(
                new CsvFixture.Row("900001", 0, "A-0007", dos, dos, "60000.00", "PAID"),
                new CsvFixture.Row("900002", 0, "A-0001", dos, dos, "40000.00", "PAID"))), 1L);

        var analyst = new AppUserPrincipal(1L, "analyst@example.test", "x", UserRole.ANALYST, Set.of());
        var rows = spendService.spendForGroupYear(ga, py2026, analyst).rows();

        assertThat(rows).extracting(SpendRow::memberExternalId).containsExactly("A-0001", "A-0007");
    }
}
