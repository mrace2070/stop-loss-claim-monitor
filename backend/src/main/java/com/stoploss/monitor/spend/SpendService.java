package com.stoploss.monitor.spend;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.stoploss.monitor.security.AppUserPrincipal;
import com.stoploss.monitor.security.GroupAccess;

import lombok.RequiredArgsConstructor;

/**
 * Per-member spend for one (group, policy year). Reads from {@code claim_version}
 * on every call — the fact table is small enough that a materialised spend row
 * would be more trouble than it's worth at this volume.
 */
@Service
@RequiredArgsConstructor
public class SpendService {

    private final JdbcTemplate jdbc;
    private final GroupAccess groupAccess;

    public SpendResponse spendForGroupYear(long groupId, long policyYearId, AppUserPrincipal principal) {
        groupAccess.assertCanRead(principal, groupId);

        // Confirm the policy_year actually belongs to the group — otherwise a
        // broker could probe spend for a policy year of a group they do own but
        // via a different group's id in the URL and discover membership.
        Long pyGroup = jdbc.query(
                "SELECT group_id FROM policy_year WHERE id = ?",
                rs -> rs.next() ? rs.getLong(1) : null, policyYearId);
        if (pyGroup == null || pyGroup != groupId) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "policy year not in this group");
        }

        // Only members with at least one claim_version in this year come back,
        // so the response is bounded by claim activity rather than group size.
        // A member whose only claim was reversed to $0 still appears (claim_version
        // row still exists, with is_void=true → spend sums to 0).
        //
        // CTE is scoped to this group — without the JOIN to `claim`, the inner
        // SELECT would build the latest-version map across every tenant.
        String sql = """
                WITH latest AS (
                    SELECT cv.claim_id, MAX(cv.version) AS v
                    FROM claim_version cv
                    JOIN claim c ON c.id = cv.claim_id
                    WHERE c.group_id = ?
                    GROUP BY cv.claim_id
                )
                SELECT m.id,
                       m.external_id,
                       m.first_name,
                       m.last_name,
                       SUM(CASE WHEN cv.is_void THEN 0 ELSE cv.amount_cents END) AS spend_cents,
                       COALESCE(l.specific_deductible_cents, py.specific_deductible_cents) AS ded_cents,
                       (l.specific_deductible_cents IS NOT NULL) AS laser_applied
                FROM claim_version cv
                JOIN latest ON cv.claim_id = latest.claim_id AND cv.version = latest.v
                JOIN member m       ON m.id = cv.member_id
                JOIN policy_year py ON py.id = cv.policy_year_id
                LEFT JOIN laser l   ON l.member_id = m.id AND l.policy_year_id = py.id
                WHERE m.group_id = ? AND py.id = ?
                GROUP BY m.id, m.external_id, m.first_name, m.last_name,
                         l.specific_deductible_cents, py.specific_deductible_cents
                -- Closest to the deductible first (% used, not $), so a lasered member
                -- with a high deductible ranks by their own risk. Aliases can't be
                -- used inside an ORDER BY expression, hence the repeated SUM/COALESCE.
                -- Both deductible columns are CHECK (> 0), so no divide-by-zero.
                ORDER BY SUM(CASE WHEN cv.is_void THEN 0 ELSE cv.amount_cents END)::numeric
                         / COALESCE(l.specific_deductible_cents, py.specific_deductible_cents) DESC,
                         m.external_id
                """;
        List<SpendRow> rows = jdbc.query(sql, (rs, i) -> {
            long spend = rs.getLong("spend_cents");
            long ded = rs.getLong("ded_cents");
            var ms = SpendCalculator.compute(spend, ded);
            return new SpendRow(
                    rs.getLong("id"),
                    rs.getString("external_id"),
                    displayName(rs.getString("first_name"), rs.getString("last_name")),
                    ms.spendCents(),
                    ms.deductibleCents(),
                    ms.pctUsed(),
                    ms.excessCents(),
                    rs.getBoolean("laser_applied"));
        }, groupId, groupId, policyYearId);

        Integer memberCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM member WHERE group_id = ?", Integer.class, groupId);
        return new SpendResponse(memberCount == null ? 0 : memberCount, rows);
    }

    private static String displayName(String first, String last) {
        if (first == null && last == null) return null;
        if (first == null) return last;
        if (last == null) return first;
        return first + " " + last;
    }
}
