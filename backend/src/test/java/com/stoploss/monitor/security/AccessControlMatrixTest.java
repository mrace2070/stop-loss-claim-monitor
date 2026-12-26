package com.stoploss.monitor.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.stoploss.monitor.support.ClaimDbCleanup;
import com.stoploss.monitor.support.JwtTestSupport;

/**
 * Phase 5D — the full tenancy + role access-control matrix.
 *
 * <p>Three identities (seeded by {@code SeedLoader}): the analyst, broker A
 * (GA only), broker B (GB only). JWTs are minted through the live
 * {@link JwtTestSupport}, so the test exercises the real
 * {@code JwtAuthenticationFilter} + {@code GroupAccess.assertCanRead} +
 * {@code @PreAuthorize} path together — the way a browser's bearer-token call
 * would.
 *
 * <p>shortcut: the {@code @BeforeEach} seeds one {@code claim_file} and one
 * {@code alert} into Group B via raw SQL so cross-tenant ids exist. If a
 * future migration adds a NOT NULL column to either table, this seed updates
 * here, not inline in each test.
 */
@SpringBootTest
@Import(JwtTestSupport.class)
class AccessControlMatrixTest {

    private static final String ANALYST = "analyst@example.test";
    private static final String BROKER_A = "broker.a@example.test";

    @Autowired WebApplicationContext ctx;
    @Autowired JwtTestSupport jwt;
    @Autowired JdbcTemplate jdbc;

    private MockMvc mvc;

    private long gaGroupId;
    private long gbGroupId;
    private long gaPolicyYearId;
    private long gbPolicyYearId;
    private long gbFileId;
    private long gbAlertId;
    private long gaAlertId;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(ctx).apply(
                org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers
                        .springSecurity()).build();

        ClaimDbCleanup.wipeClaimTables(jdbc);

        gaGroupId = jdbc.queryForObject(
                "SELECT id FROM employer_group WHERE external_id = 'GA'", Long.class);
        gbGroupId = jdbc.queryForObject(
                "SELECT id FROM employer_group WHERE external_id = 'GB'", Long.class);
        gaPolicyYearId = jdbc.queryForObject(
                "SELECT id FROM policy_year WHERE group_id = ? ORDER BY start_date LIMIT 1",
                Long.class, gaGroupId);
        gbPolicyYearId = jdbc.queryForObject(
                "SELECT id FROM policy_year WHERE group_id = ? ORDER BY start_date LIMIT 1",
                Long.class, gbGroupId);

        gbFileId = jdbc.queryForObject(
                "INSERT INTO claim_file (group_id, filename, content_hash)"
                        + " VALUES (?, 'GB_seed.csv', ?) RETURNING id",
                Long.class, gbGroupId, "ac-seed-gb-" + System.nanoTime());
        gbAlertId = seedAlert(gbGroupId, gbPolicyYearId);
        gaAlertId = seedAlert(gaGroupId, gaPolicyYearId);
    }

    private long seedAlert(long groupId, long policyYearId) {
        Long memberId = jdbc.queryForObject(
                "SELECT id FROM member WHERE group_id = ? ORDER BY id LIMIT 1", Long.class, groupId);
        return jdbc.queryForObject(
                "INSERT INTO alert (member_id, policy_year_id, threshold, status,"
                        + " spend_cents_at_fire, deductible_cents_at_fire)"
                        + " VALUES (?, ?, 50, 'OPEN', 30000, 50000) RETURNING id",
                Long.class, memberId, policyYearId);
    }

    // ---------- broker A → group B: 403 on every tenant-scoped GET ----------

    @Test void brokerCannotListOtherGroupsClaimFiles() throws Exception {
        probeGet("/api/groups/" + gbGroupId + "/claim-files", BROKER_A, 403);
    }

    @Test void brokerCannotListOtherGroupsPolicyYears() throws Exception {
        probeGet("/api/groups/" + gbGroupId + "/policy-years", BROKER_A, 403);
    }

    @Test void brokerCannotReadOtherGroupsSpend() throws Exception {
        probeGet("/api/groups/" + gbGroupId + "/spend?policyYearId=" + gbPolicyYearId, BROKER_A, 403);
    }

    @Test void brokerCannotListOtherGroupsAlerts() throws Exception {
        probeGet("/api/groups/" + gbGroupId + "/alerts", BROKER_A, 403);
    }

    @Test void brokerCannotListOtherGroupsMembers() throws Exception {
        probeGet("/api/groups/" + gbGroupId + "/members", BROKER_A, 403);
    }

    @Test void brokerCannotListErrorsOfOtherGroupsFile() throws Exception {
        probeGet("/api/claim-files/" + gbFileId + "/errors", BROKER_A, 403);
    }

    @Test void brokerCannotUploadToOtherGroup() throws Exception {
        // 403 lands on the role check (upload is analyst-only) before the group
        // check runs. Covers both bases: a broker never reaches the ingest tx.
        mvc.perform(multipart("/api/groups/" + gbGroupId + "/claim-files")
                        .file(new MockMultipartFile("file", "GB_x.csv", "text/csv",
                                "stub".getBytes(StandardCharsets.UTF_8)))
                        .header(HttpHeaders.AUTHORIZATION, jwt.bearerFor(BROKER_A)))
                .andExpect(status().isForbidden());
    }

    @Test void brokerCannotAcknowledgeOtherGroupsAlert() throws Exception {
        mvc.perform(post("/api/alerts/" + gbAlertId + "/acknowledge")
                        .header(HttpHeaders.AUTHORIZATION, jwt.bearerFor(BROKER_A))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"x\"}"))
                .andExpect(status().isForbidden());
    }

    // ---------- broker A → own group A: 200 on every GET ----------

    @Test void brokerCanListOwnGroupsClaimFiles() throws Exception {
        probeGet("/api/groups/" + gaGroupId + "/claim-files", BROKER_A, 200);
    }

    @Test void brokerCanListOwnGroupsPolicyYears() throws Exception {
        probeGet("/api/groups/" + gaGroupId + "/policy-years", BROKER_A, 200);
    }

    @Test void brokerCanReadOwnGroupsSpend() throws Exception {
        probeGet("/api/groups/" + gaGroupId + "/spend?policyYearId=" + gaPolicyYearId, BROKER_A, 200);
    }

    @Test void brokerCanListOwnGroupsAlerts() throws Exception {
        probeGet("/api/groups/" + gaGroupId + "/alerts", BROKER_A, 200);
    }

    @Test void brokerCanListOwnGroupsMembers() throws Exception {
        probeGet("/api/groups/" + gaGroupId + "/members", BROKER_A, 200);
    }

    // ---------- broker A → own group A, analyst-only writes: 403 ----------

    @Test void brokerCannotUploadEvenToOwnGroup() throws Exception {
        mvc.perform(multipart("/api/groups/" + gaGroupId + "/claim-files")
                        .file(new MockMultipartFile("file", "GA_x.csv", "text/csv",
                                "stub".getBytes(StandardCharsets.UTF_8)))
                        .header(HttpHeaders.AUTHORIZATION, jwt.bearerFor(BROKER_A)))
                .andExpect(status().isForbidden());
    }

    @Test void brokerCannotAcknowledgeEvenInOwnGroup() throws Exception {
        mvc.perform(post("/api/alerts/" + gaAlertId + "/acknowledge")
                        .header(HttpHeaders.AUTHORIZATION, jwt.bearerFor(BROKER_A))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"x\"}"))
                .andExpect(status().isForbidden());
    }

    // ---------- analyst, policy-year blur across groups → 404 ----------

    @Test void analystWithOtherGroupsPolicyYearGets404() throws Exception {
        // Analyst passes GroupAccess; SpendService then catches the mismatched
        // policy_year → group and returns 404 to avoid leaking membership.
        probeGet("/api/groups/" + gaGroupId + "/spend?policyYearId=" + gbPolicyYearId, ANALYST, 404);
    }

    // ---------- cross-group alert queue: analyst only ----------

    @Test void brokerCannotListEveryGroupsAlerts() throws Exception {
        probeGet("/api/alerts", BROKER_A, 403);
    }

    @Test void analystListsAlertsAcrossAllGroups() throws Exception {
        mvc.perform(get("/api/alerts?status=OPEN").header(HttpHeaders.AUTHORIZATION, jwt.bearerFor(ANALYST)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].id").value(
                        org.hamcrest.Matchers.containsInAnyOrder((int) gaAlertId, (int) gbAlertId)));
    }

    @Autowired JwtService jwtService;

    @Test void validTokenForADeletedUserGets401() throws Exception {
        String token = jwtService.create(new AppUserPrincipal(
                999_999L, "deleted@example.test", null, com.stoploss.monitor.user.UserRole.ANALYST,
                java.util.Set.of()));
        mvc.perform(get("/api/groups").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    // ---------- helper ----------

    private void probeGet(String path, String email, int expected) throws Exception {
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, jwt.bearerFor(email)))
                .andExpect(status().is(expected));
    }
}
