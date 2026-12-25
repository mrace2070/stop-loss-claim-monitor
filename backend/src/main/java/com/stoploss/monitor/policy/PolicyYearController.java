package com.stoploss.monitor.policy;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.stoploss.monitor.security.AppUserPrincipal;
import com.stoploss.monitor.security.GroupAccess;

import lombok.RequiredArgsConstructor;

/**
 * Lists policy years for one group so the UI dropdown has stable options.
 * Kept JdbcTemplate-only because no other code path needs a PolicyYear entity yet.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class PolicyYearController {

    private final JdbcTemplate jdbc;
    private final GroupAccess groupAccess;

    @GetMapping("/groups/{groupId}/policy-years")
    public List<PolicyYearView> list(
            @PathVariable Long groupId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        groupAccess.assertCanRead(principal, groupId);
        return jdbc.query(
                "SELECT id, start_date, end_date, specific_deductible_cents"
                        + " FROM policy_year WHERE group_id = ? ORDER BY start_date",
                (rs, i) -> new PolicyYearView(
                        rs.getLong("id"),
                        rs.getObject("start_date").toString(),
                        rs.getObject("end_date").toString(),
                        rs.getLong("specific_deductible_cents")),
                groupId);
    }

    public record PolicyYearView(Long id, String startDate, String endDate, long deductibleCents) {}
}
