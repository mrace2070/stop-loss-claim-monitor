package com.stoploss.monitor.alert;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Picks the 50/75/100 thresholds that should fire for a given spend + deductible,
 * given which thresholds already have an alert row. Pure — no DB, no Spring.
 *
 * <p>Rule 3 of the alerts spec ("if spend drops and rises again, do not re-fire")
 * falls out of the {@code alreadyFired} guard: once a threshold has a row, it
 * stays in {@code alreadyFired} forever. The {@code UNIQUE (member, policy_year,
 * threshold)} index in the schema is the second belt.
 */
public final class AlertEvaluator {

    public static final List<Integer> THRESHOLDS = List.of(50, 75, 100);

    private AlertEvaluator() {}

    public static List<Integer> thresholdsToFire(long spendCents, long deductibleCents,
                                                 Set<Integer> alreadyFired) {
        if (deductibleCents <= 0) {
            return List.of();
        }
        List<Integer> out = new ArrayList<>();
        for (int t : THRESHOLDS) {
            if (alreadyFired.contains(t)) {
                continue;
            }
            // spend * 100 >= t * ded, i.e. spend >= t% of deductible, without floating point.
            if (spendCents * 100L >= (long) t * deductibleCents) {
                out.add(t);
            }
        }
        return out;
    }
}
