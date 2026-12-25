package com.stoploss.monitor.spend;

/**
 * Pure arithmetic for a single (member, policy year). No Spring, no DB — the
 * spend sum is already computed by the query that reads current versions only.
 * This class only packages ratio + excess so the SQL stays dumb.
 *
 * <p>pctUsed is integer-floored; a spend of 49.9% of the deductible shows 49.
 * The alert evaluator compares via {@code spend * 100 &gt;= threshold * ded}
 * so no information is lost there.
 */
public final class SpendCalculator {

    private SpendCalculator() {}

    public record MemberYearSpend(long spendCents, long deductibleCents, int pctUsed, long excessCents) {}

    public static MemberYearSpend compute(long spendCents, long deductibleCents) {
        if (deductibleCents <= 0) {
            // policy_year CHECK forbids this, but be explicit rather than divide by zero.
            throw new IllegalArgumentException("deductibleCents must be > 0, was " + deductibleCents);
        }
        int pctUsed = (int) ((spendCents * 100L) / deductibleCents);
        long excess = Math.max(0L, spendCents - deductibleCents);
        return new MemberYearSpend(spendCents, deductibleCents, pctUsed, excess);
    }
}
