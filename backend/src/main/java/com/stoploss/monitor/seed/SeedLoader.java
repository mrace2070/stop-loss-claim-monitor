package com.stoploss.monitor.seed;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Loads reference data (employer groups, policy years, members, lasers)
 * and three seed users (one analyst, one broker per group) on startup.
 *
 * <p>Idempotent: if any {@code employer_group} rows already exist, the
 * loader short-circuits. Individual inserts also use
 * {@code ON CONFLICT DO NOTHING} so a partial seed is safe to resume.
 *
 * <p>Disable in a particular profile with
 * {@code app.seed.load-on-startup=false}.
 *
 * <p>Why Java and not a Flyway SQL migration: bcrypt password hashes are
 * generated at runtime from the chosen encoder, and the laser rows need
 * a surrogate-key lookup against the just-inserted policy_year rows,
 * which is cleaner as code than as repeat-safe DML.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(
        value = "app.seed.load-on-startup",
        havingValue = "true",
        matchIfMissing = true)
public class SeedLoader implements ApplicationRunner {

    private static final String DEFAULT_SEED_PASSWORD = "password";

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final ResourceLoader resourceLoader;

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if (hasExistingGroups()) {
            log.info("Seed data already present; skipping reference-data load.");
            return;
        }
        log.info("Loading reference seed data from classpath:seed/ ...");
        int groups      = seedGroups();
        int policyYears = seedPolicyYears();
        int members     = seedMembers();
        int lasers      = seedLasers();
        int users       = seedUsersAndTenancy();
        log.info("Seed load complete: {} groups, {} policy years, {} members, {} lasers, {} users.",
                groups, policyYears, members, lasers, users);
    }

    private boolean hasExistingGroups() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM employer_group", Integer.class);
        return count != null && count > 0;
    }

    private int seedGroups() throws IOException {
        Set<String> seen = new HashSet<>();
        int inserted = 0;
        try (Reader r = openSeed("policies.csv"); CSVParser parser = csv(r)) {
            for (CSVRecord row : parser) {
                String externalId = row.get("group_id");
                if (!seen.add(externalId)) {
                    continue;
                }
                inserted += jdbc.update(
                        "INSERT INTO employer_group (external_id, name) VALUES (?, ?)"
                                + " ON CONFLICT (external_id) DO NOTHING",
                        externalId, row.get("group_name"));
            }
        }
        return inserted;
    }

    private int seedPolicyYears() throws IOException {
        int inserted = 0;
        try (Reader r = openSeed("policies.csv"); CSVParser parser = csv(r)) {
            for (CSVRecord row : parser) {
                inserted += jdbc.update(
                        "INSERT INTO policy_year (group_id, start_date, end_date, specific_deductible_cents)"
                                + " SELECT g.id, ?, ?, ?"
                                + " FROM employer_group g WHERE g.external_id = ?"
                                + " ON CONFLICT (group_id, start_date) DO NOTHING",
                        LocalDate.parse(row.get("policy_start")),
                        LocalDate.parse(row.get("policy_end")),
                        parseDollarsToCents(row.get("specific_deductible")),
                        row.get("group_id"));
            }
        }
        return inserted;
    }

    private int seedMembers() throws IOException {
        int inserted = 0;
        try (Reader r = openSeed("members.csv"); CSVParser parser = csv(r)) {
            for (CSVRecord row : parser) {
                inserted += jdbc.update(
                        "INSERT INTO member"
                                + " (group_id, external_id, first_name, last_name, date_of_birth, relationship)"
                                + " SELECT g.id, ?, ?, ?, ?, ?"
                                + " FROM employer_group g WHERE g.external_id = ?"
                                + " ON CONFLICT (group_id, external_id) DO NOTHING",
                        row.get("member_id"),
                        row.get("first_name"),
                        row.get("last_name"),
                        parseOptionalDate(row.get("date_of_birth")),
                        row.get("relationship"),
                        row.get("group_id"));
            }
        }
        return inserted;
    }

    private int seedLasers() throws IOException {
        int inserted = 0;
        try (Reader r = openSeed("lasers.csv"); CSVParser parser = csv(r)) {
            for (CSVRecord row : parser) {
                String groupExternalId  = row.get("group_id");
                String memberExternalId = row.get("member_id");
                LocalDate policyStart   = LocalDate.parse(row.get("policy_start"));
                long deductibleCents    = parseDollarsToCents(row.get("specific_deductible"));
                int n = jdbc.update(
                        "INSERT INTO laser (group_id, member_id, policy_year_id, specific_deductible_cents)"
                                + " SELECT g.id, m.id, py.id, ?"
                                + " FROM employer_group g"
                                + " JOIN member m       ON m.group_id = g.id AND m.external_id = ?"
                                + " JOIN policy_year py ON py.group_id = g.id AND py.start_date = ?"
                                + " WHERE g.external_id = ?"
                                + " ON CONFLICT (member_id, policy_year_id) DO NOTHING",
                        deductibleCents, memberExternalId, policyStart, groupExternalId);
                if (n == 0) {
                    log.warn("Laser skipped: group={} member={} policy_start={}"
                                    + " (no matching policy year or member).",
                            groupExternalId, memberExternalId, policyStart);
                }
                inserted += n;
            }
        }
        return inserted;
    }

    private int seedUsersAndTenancy() {
        String hash = passwordEncoder.encode(DEFAULT_SEED_PASSWORD);
        int inserted = 0;
        inserted += insertUser("analyst@example.test",  hash, "ANALYST");
        inserted += insertUser("broker.a@example.test", hash, "BROKER");
        inserted += insertUser("broker.b@example.test", hash, "BROKER");
        linkBrokerToGroup("broker.a@example.test", "GA");
        linkBrokerToGroup("broker.b@example.test", "GB");
        return inserted;
    }

    private int insertUser(String email, String hash, String role) {
        return jdbc.update(
                "INSERT INTO app_user (email, password_hash, role) VALUES (?, ?, ?)"
                        + " ON CONFLICT (email) DO NOTHING",
                email, hash, role);
    }

    private void linkBrokerToGroup(String email, String groupExternalId) {
        int n = jdbc.update(
                "INSERT INTO user_group_access (user_id, group_id)"
                        + " SELECT u.id, g.id FROM app_user u, employer_group g"
                        + " WHERE u.email = ? AND g.external_id = ?"
                        + " ON CONFLICT DO NOTHING",
                email, groupExternalId);
        if (n == 0) {
            log.warn("Could not link broker {} to group {}; one of them is missing.",
                    email, groupExternalId);
        }
    }

    private Reader openSeed(String name) throws IOException {
        return new InputStreamReader(
                resourceLoader.getResource("classpath:seed/" + name).getInputStream(),
                StandardCharsets.UTF_8);
    }

    private static CSVParser csv(Reader r) throws IOException {
        return CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .build()
                .parse(r);
    }

    private static long parseDollarsToCents(String raw) {
        String cleaned = raw.replace(",", "").replace("$", "").trim();
        return new BigDecimal(cleaned)
                .movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    private static LocalDate parseOptionalDate(String s) {
        return (s == null || s.isBlank()) ? null : LocalDate.parse(s.trim());
    }
}
