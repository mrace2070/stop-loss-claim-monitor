package com.stoploss.monitor.member;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.stoploss.monitor.security.AppUserPrincipal;
import com.stoploss.monitor.security.GroupAccess;

import lombok.RequiredArgsConstructor;

/**
 * Lists members for one group with keyset-ready pagination. Kept
 * JdbcTemplate-only — a projection endpoint does not need a JPA entity, and
 * ingest's member lookup map already runs the same query inline.
 *
 * <p>Sort order: newest-added first (created_at DESC, id DESC). The secondary
 * {@code id DESC} makes the sort deterministic when seed data lands with
 * identical timestamps (the whole seed runs in milliseconds).
 *
 * <p>Response caps {@code size} at 100 to keep a mischievous caller from
 * pulling the full roster as one page.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class MemberController {

    private static final int DEFAULT_PAGE_SIZE = 25;
    private static final int MAX_PAGE_SIZE = 100;

    private final JdbcTemplate jdbc;
    private final GroupAccess groupAccess;

    @GetMapping("/groups/{groupId}/members")
    public MembersPage list(
            @PathVariable Long groupId,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "" + DEFAULT_PAGE_SIZE) int size,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        groupAccess.assertCanRead(principal, groupId);

        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.max(page, 0);
        int offset = safePage * safeSize;

        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM member WHERE group_id = ?", Long.class, groupId);
        long totalElements = total == null ? 0L : total;

        List<MemberView> content = jdbc.query(
                "SELECT id, external_id, first_name, last_name, date_of_birth, relationship, created_at"
                        + " FROM member WHERE group_id = ?"
                        + " ORDER BY created_at DESC, id DESC"
                        + " LIMIT ? OFFSET ?",
                (rs, i) -> new MemberView(
                        rs.getLong("id"),
                        rs.getString("external_id"),
                        rs.getString("first_name"),
                        rs.getString("last_name"),
                        rs.getObject("date_of_birth") == null ? null : rs.getObject("date_of_birth").toString(),
                        rs.getString("relationship"),
                        rs.getObject("created_at") == null ? null : rs.getObject("created_at").toString()),
                groupId, safeSize, offset);

        int totalPages = safeSize == 0 ? 0 : (int) Math.ceil(totalElements / (double) safeSize);
        return new MembersPage(content, safePage, safeSize, totalElements, totalPages);
    }

    public record MembersPage(
            List<MemberView> content,
            int page,
            int size,
            long totalElements,
            int totalPages) {}

    public record MemberView(
            Long id,
            String externalId,
            String firstName,
            String lastName,
            String dateOfBirth,
            String relationship,
            String createdAt) {}
}
