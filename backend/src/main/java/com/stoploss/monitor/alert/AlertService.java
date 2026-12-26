package com.stoploss.monitor.alert;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.stoploss.monitor.security.AppUserPrincipal;
import com.stoploss.monitor.security.GroupAccess;
import com.stoploss.monitor.user.UserRole;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Alert firing + listing + acknowledge.
 *
 * <p>Firing is called from the ingest tx after the file's claim_version rows land.
 * The at-most-once rule and the OPEN/ACKNOWLEDGED lifecycle are DB constraints;
 * the service only picks the thresholds to fire for each (member, policy_year)
 * the file touched and inserts rows via {@code ON CONFLICT DO NOTHING}.
 *
 * <p>Fire path uses one aggregate query to collect spend + applicable deductible
 * + already-fired thresholds for every touched pair, then loops the inserts.
 * Avoids the N+1 round-trip storm the previous implementation had at scale.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AlertService {

    private final JdbcTemplate jdbc;
    private final GroupAccess groupAccess;

    /**
     * Fire alerts for every (member, policy_year) the given file touched, inside
     * the caller's transaction. Returns the alerts that actually fired (new rows).
     */
    @Transactional(rollbackFor = Exception.class, timeout = 60)
    public List<FiredAlertView> fireForFile(long fileId) {
        List<TouchedPair> pairs = loadTouchedPairs(fileId);
        if (pairs.isEmpty()) {
            return List.of();
        }
        List<FiredAlertView> fired = new ArrayList<>();
        for (TouchedPair p : pairs) {
            List<Integer> toFire = AlertEvaluator.thresholdsToFire(
                    p.spendCents, p.deductibleCents, p.alreadyFired);
            for (int threshold : toFire) {
                // ON CONFLICT DO NOTHING RETURNING id returns zero rows when another
                // tx inserted the same (member, py, threshold) first — query(List)
                // handles that cleanly where queryForObject would throw.
                List<Long> ids = jdbc.query(
                        "INSERT INTO alert (member_id, policy_year_id, threshold, status,"
                                + " spend_cents_at_fire, deductible_cents_at_fire)"
                                + " VALUES (?, ?, ?, 'OPEN', ?, ?)"
                                + " ON CONFLICT (member_id, policy_year_id, threshold) DO NOTHING"
                                + " RETURNING id",
                        (rs, i) -> rs.getLong(1),
                        p.memberId, p.policyYearId, threshold, p.spendCents, p.deductibleCents);
                if (!ids.isEmpty()) {
                    fired.add(new FiredAlertView(ids.get(0), p.memberId, p.memberExternalId,
                            p.policyYearId, threshold, p.spendCents, p.deductibleCents));
                }
            }
        }
        if (!fired.isEmpty()) {
            log.info("Fired {} alert(s) for file id={}", fired.size(), fileId);
        }
        return fired;
    }

    /**
     * One aggregate query per upload. For every (member, policy_year) touched
     * by the file, returns current spend (summed over current versions only,
     * void→0), the applicable deductible (laser override then policy-year),
     * and a comma-separated list of thresholds already fired. Replaces the
     * previous three queries per pair.
     */
    private List<TouchedPair> loadTouchedPairs(long fileId) {
        String sql = """
                WITH touched AS (
                    SELECT DISTINCT member_id, policy_year_id
                    FROM claim_version
                    WHERE source_file_id = ? AND policy_year_id IS NOT NULL
                ),
                -- Latest version per claim, scoped to the one group this file belongs to
                -- so the inner map does not scan the whole claim_version table.
                latest AS (
                    SELECT cv.claim_id, MAX(cv.version) AS v
                    FROM claim_version cv
                    JOIN claim c ON c.id = cv.claim_id
                    WHERE c.group_id = (SELECT group_id FROM claim_file WHERE id = ?)
                    GROUP BY cv.claim_id
                ),
                spend_by_pair AS (
                    SELECT cv.member_id, cv.policy_year_id,
                           SUM(CASE WHEN cv.is_void THEN 0 ELSE cv.amount_cents END) AS spend_cents
                    FROM claim_version cv
                    JOIN latest  ON cv.claim_id = latest.claim_id AND cv.version = latest.v
                    JOIN touched ON touched.member_id = cv.member_id
                               AND touched.policy_year_id = cv.policy_year_id
                    GROUP BY cv.member_id, cv.policy_year_id
                )
                SELECT t.member_id,
                       t.policy_year_id,
                       m.external_id AS member_external_id,
                       COALESCE(sbp.spend_cents, 0) AS spend_cents,
                       COALESCE(l.specific_deductible_cents, py.specific_deductible_cents) AS ded_cents,
                       COALESCE(
                           (SELECT string_agg(a.threshold::text, ',' ORDER BY a.threshold)
                              FROM alert a
                             WHERE a.member_id = t.member_id AND a.policy_year_id = t.policy_year_id),
                           '') AS already_fired_csv
                FROM touched t
                JOIN member m       ON m.id = t.member_id
                JOIN policy_year py ON py.id = t.policy_year_id
                LEFT JOIN spend_by_pair sbp
                       ON sbp.member_id = t.member_id AND sbp.policy_year_id = t.policy_year_id
                LEFT JOIN laser l
                       ON l.member_id = t.member_id AND l.policy_year_id = t.policy_year_id
                """;
        return jdbc.query(sql, (rs, i) -> new TouchedPair(
                rs.getLong("member_id"),
                rs.getLong("policy_year_id"),
                rs.getString("member_external_id"),
                rs.getLong("spend_cents"),
                rs.getLong("ded_cents"),
                parseThresholds(rs.getString("already_fired_csv"))),
                fileId, fileId);
    }

    private static Set<Integer> parseThresholds(String csv) {
        if (csv == null || csv.isEmpty()) return Set.of();
        Set<Integer> out = new HashSet<>();
        for (String s : csv.split(",")) {
            out.add(Integer.parseInt(s.trim()));
        }
        return out;
    }

    private record TouchedPair(
            long memberId,
            long policyYearId,
            String memberExternalId,
            long spendCents,
            long deductibleCents,
            Set<Integer> alreadyFired) {}

    // ---- list + acknowledge --------------------------------------------------

    public AlertsPage listForGroup(long groupId, AlertStatus statusFilter,
                                   int page, int size, AppUserPrincipal principal) {
        groupAccess.assertCanRead(principal, groupId);
        return list(groupId, statusFilter, page, size);
    }

    /** Every group's alerts, newest first: the analyst's cross-group queue. Brokers get 403. */
    public AlertsPage listAllGroups(AlertStatus statusFilter, int page, int size, AppUserPrincipal principal) {
        if (principal.role() != UserRole.ANALYST) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Analysts only");
        }
        return list(null, statusFilter, page, size);
    }

    /** groupId null = all groups; callers have already checked access. */
    private AlertsPage list(Long groupId, AlertStatus statusFilter, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        int offset = safePage * safeSize;

        List<Object> countArgs = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE TRUE");
        if (groupId != null) {
            where.append(" AND m.group_id = ?");
            countArgs.add(groupId);
        }
        if (statusFilter != null) {
            where.append(" AND a.status = ?");
            countArgs.add(statusFilter.name());
        }
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM alert a JOIN member m ON m.id = a.member_id" + where,
                Long.class, countArgs.toArray());
        long totalElements = total == null ? 0L : total;

        String listSql = ALERT_SELECT
                + where
                + " ORDER BY a.fired_at DESC, a.id DESC"
                + " LIMIT ? OFFSET ?";
        List<Object> listArgs = new ArrayList<>(countArgs);
        listArgs.add(safeSize);
        listArgs.add(offset);

        List<AlertView> content = jdbc.query(listSql, AlertService::mapAlert, listArgs.toArray());

        int totalPages = (int) Math.ceil(totalElements / (double) safeSize);
        return new AlertsPage(content, safePage, safeSize, totalElements, totalPages);
    }

    // Shared by the list and the single-alert read so the two can't drift apart.
    private static final String ALERT_SELECT = "SELECT a.id, m.group_id, m.id AS member_id, m.external_id,"
            + " m.first_name, m.last_name,"
            + " py.id AS py_id, py.start_date, py.end_date,"
            + " a.threshold, a.status, a.spend_cents_at_fire, a.deductible_cents_at_fire,"
            + " a.fired_at, a.acknowledged_at, a.acknowledged_by_email, a.note"
            + " FROM alert a"
            + " JOIN member m       ON m.id = a.member_id"
            + " JOIN policy_year py ON py.id = a.policy_year_id";

    private static AlertView mapAlert(ResultSet rs, int rowNum) throws SQLException {
        return new AlertView(
                rs.getLong("id"),
                rs.getLong("group_id"),
                rs.getLong("member_id"),
                rs.getString("external_id"),
                displayName(rs.getString("first_name"), rs.getString("last_name")),
                rs.getLong("py_id"),
                rs.getObject("start_date").toString(),
                rs.getObject("end_date").toString(),
                rs.getInt("threshold"),
                AlertStatus.valueOf(rs.getString("status")),
                rs.getLong("spend_cents_at_fire"),
                rs.getLong("deductible_cents_at_fire"),
                toInstant(rs.getTimestamp("fired_at")),
                toInstant(rs.getTimestamp("acknowledged_at")),
                rs.getString("acknowledged_by_email"),
                rs.getString("note"));
    }

    /** Reads one alert by id. (It used to search the group's newest 100 and miss older ones.) */
    private AlertView findOne(long alertId) {
        List<AlertView> found = jdbc.query(ALERT_SELECT + " WHERE a.id = ?", AlertService::mapAlert, alertId);
        return found.isEmpty() ? null : found.get(0);
    }

    @Transactional(rollbackFor = Exception.class, timeout = 10)
    public AlertView acknowledge(long alertId, String note, AppUserPrincipal principal) {
        Long groupId = jdbc.query(
                "SELECT m.group_id FROM alert a JOIN member m ON m.id = a.member_id WHERE a.id = ?",
                rs -> rs.next() ? rs.getLong(1) : null, alertId);
        if (groupId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "alert not found");
        }
        groupAccess.assertCanRead(principal, groupId);

        int updated = jdbc.update(
                "UPDATE alert SET status = 'ACKNOWLEDGED', note = ?,"
                        + " acknowledged_by_user_id = ?, acknowledged_by_email = ?,"
                        + " acknowledged_at = now()"
                        + " WHERE id = ? AND status = 'OPEN'",
                note, principal.id(), principal.email(), alertId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "alert is not open");
        }
        AlertView view = findOne(alertId);
        if (view == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "alert disappeared");
        }
        return view;
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static String displayName(String first, String last) {
        if (first == null && last == null) return null;
        if (first == null) return last;
        if (last == null) return first;
        return first + " " + last;
    }
}
