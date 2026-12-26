package com.stoploss.monitor.support;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Wipes every table the ingest transaction writes, child-first so FK
 * constraints are satisfied. One place to update when a new table joins
 * the ingest tx.
 */
public final class ClaimDbCleanup {

    private ClaimDbCleanup() {}

    public static void wipeClaimTables(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM alert");
        jdbc.update("DELETE FROM claim_row_error");
        jdbc.update("DELETE FROM claim_version");
        jdbc.update("DELETE FROM claim");
        jdbc.update("DELETE FROM claim_file");
    }
}
