package com.stoploss.monitor.alert;

/**
 * The slim shape surfaced inside the upload response — enough to tell the
 * analyst what just fired without a second round trip.
 */
public record FiredAlertView(
        Long alertId,
        Long memberId,
        String memberExternalId,
        Long policyYearId,
        int threshold,
        long spendCents,
        long deductibleCents) {
}
