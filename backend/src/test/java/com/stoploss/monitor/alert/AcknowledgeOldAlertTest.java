package com.stoploss.monitor.alert;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.stoploss.monitor.security.AppUserPrincipal;
import com.stoploss.monitor.support.ClaimDbCleanup;
import com.stoploss.monitor.user.UserRole;

/**
 * Regression: acknowledging used to read the alert back from the group's 100
 * newest alerts, so any older alert answered 404 and the acknowledge rolled back.
 */
@SpringBootTest
class AcknowledgeOldAlertTest {

    @Autowired AlertService alertService;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        ClaimDbCleanup.wipeClaimTables(jdbc);
    }

    @Test
    void canAcknowledgeAnAlertOlderThanTheNewestHundred() {
        // 120 open alerts in Group A, each an hour older than the one before.
        jdbc.update("""
                INSERT INTO alert (member_id, policy_year_id, threshold, status,
                                   spend_cents_at_fire, deductible_cents_at_fire, fired_at)
                SELECT m.id, py.id, 50, 'OPEN', 2500000, 5000000,
                       now() - (row_number() OVER (ORDER BY m.id)) * interval '1 hour'
                FROM member m
                JOIN employer_group g ON g.id = m.group_id AND g.external_id = 'GA'
                JOIN policy_year py   ON py.group_id = g.id AND py.start_date = DATE '2026-01-01'
                ORDER BY m.id
                LIMIT 120
                """);
        long oldest = jdbc.queryForObject(
                "SELECT id FROM alert ORDER BY fired_at, id LIMIT 1", Long.class);

        var analyst = new AppUserPrincipal(1L, "analyst@example.test", "x", UserRole.ANALYST, Set.of());
        AlertView view = alertService.acknowledge(oldest, "case manager assigned", analyst);

        assertThat(view.id()).isEqualTo(oldest);
        assertThat(view.status()).isEqualTo(AlertStatus.ACKNOWLEDGED);
        assertThat(view.note()).isEqualTo("case manager assigned");
        assertThat(jdbc.queryForObject("SELECT status FROM alert WHERE id = ?", String.class, oldest))
                .isEqualTo("ACKNOWLEDGED");
    }
}
