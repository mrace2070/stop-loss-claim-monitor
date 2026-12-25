package com.stoploss.monitor.spend;

/**
 * One row of the per-member spend table for a policy year. Fields the UI
 * renders directly — no further joins or arithmetic on the client.
 */
public record SpendRow(
        Long memberId,
        String memberExternalId,
        String memberName,
        long spendCents,
        long deductibleCents,
        int pctUsed,
        long excessCents,
        boolean laserApplied) {
}
