package com.stoploss.monitor.alert;

import java.time.Instant;

/**
 * Projection returned by {@code GET /api/groups/{groupId}/alerts} and by the
 * acknowledge endpoint. Carries the display fields the alert list needs without
 * forcing the UI to join member/policy_year on its own.
 */
public record AlertView(
        Long id,
        Long groupId,
        Long memberId,
        String memberExternalId,
        String memberName,
        Long policyYearId,
        String policyYearStart,
        String policyYearEnd,
        int threshold,
        AlertStatus status,
        long spendCentsAtFire,
        long deductibleCentsAtFire,
        Instant firedAt,
        Instant acknowledgedAt,
        String acknowledgedByEmail,
        String note) {
}
