package com.stoploss.monitor.ingest;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.stoploss.monitor.alert.AlertService;
import com.stoploss.monitor.alert.FiredAlertView;
import com.stoploss.monitor.claim.ClaimFile;
import com.stoploss.monitor.claim.ClaimFileRepository;
import com.stoploss.monitor.group.EmployerGroup;
import com.stoploss.monitor.group.EmployerGroupRepository;
import com.stoploss.monitor.ingest.parser.ClaimRowParser;
import com.stoploss.monitor.ingest.parser.ParsedRow;
import com.stoploss.monitor.ingest.parser.TpaOneParser;
import com.stoploss.monitor.ingest.parser.TpaTwoParser;

import lombok.extern.slf4j.Slf4j;

/**
 * Loads one TPA claims CSV into the database. Enforces the claim-version rules
 * (newest wins, older ignored, same-version-same-values no-op,
 * same-version-different-values error, reversed → $0) and makes a whole-file
 * re-upload a no-op via a SHA-256 content hash.
 *
 * <p>The whole ingest runs in one transaction (CLAUDE.md: "ingest of one file =
 * one tx"). Row-level errors land in {@code claim_row_error} and are part of
 * the successful commit; only unexpected infrastructure failures roll back.
 *
 * <p>shortcut: in-memory file + per-row DB round-trips. Fine for sub-MB monthly
 * TPA files (a few hundred rows). Swap to a streamed parse + batched inserts
 * when a single file is &gt; 50k rows or routinely &gt; 10 MB.
 */
@Service
@Slf4j
public class ClaimFileIngestService {

    private final JdbcTemplate jdbc;
    private final EmployerGroupRepository groupRepo;
    private final ClaimFileRepository claimFileRepo;
    private final AlertService alertService;
    private final List<ClaimRowParser> parsers;
    private final int maxErrorsInResponse;

    public ClaimFileIngestService(
            JdbcTemplate jdbc,
            EmployerGroupRepository groupRepo,
            ClaimFileRepository claimFileRepo,
            AlertService alertService,
            @Value("${app.ingest.max-errors-in-response:100}") int maxErrorsInResponse) {
        this.jdbc = jdbc;
        this.groupRepo = groupRepo;
        this.claimFileRepo = claimFileRepo;
        this.alertService = alertService;
        this.parsers = List.of(new TpaOneParser(), new TpaTwoParser());
        this.maxErrorsInResponse = maxErrorsInResponse;
    }

    /**
     * One transaction holds the whole file: validation, versioning, row errors
     * and alert firing. {@code rollbackFor = Exception.class} overrides Spring's
     * default of rolling back only on {@code RuntimeException}, so a checked
     * exception (e.g. IO on reading the file) also rolls back cleanly. The
     * {@code timeout} caps a runaway ingest — if a single file is still
     * holding locks past the timeout, the tx is aborted, nothing persists,
     * and the re-upload path (hash dedup) replays safely.
     */
    @Transactional(rollbackFor = Exception.class, timeout = 120)
    public IngestResult ingest(long groupId, String filename, byte[] fileBytes, Long uploadedByUserId) {
        EmployerGroup group = groupRepo.findById(groupId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown group id " + groupId));

        // Prefix check first: a file misdirected to the wrong group must be
        // rejected even if its bytes happen to match a prior upload to the
        // correct group (otherwise we'd silently return the other group's record).
        validateFilenamePrefix(filename, group.getExternalId());

        // One ingest per group at a time, held until commit. Without it two concurrent files can
        // each sum spend without the other's rows and both miss a threshold the pair crossed, and
        // two identical files race past the hash check into a unique-key error.
        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> null, groupId);

        String contentHash = sha256Hex(fileBytes);
        var existing = claimFileRepo.findByContentHash(contentHash);
        if (existing.isPresent()) {
            ClaimFile cf = existing.get();
            if (!cf.getGroupId().equals(groupId)) {
                throw new IllegalArgumentException(
                        "This file content was previously uploaded to a different group (id " + cf.getGroupId() + ")");
            }
            log.info("Claim file {} already ingested as id={}, short-circuiting.", filename, cf.getId());
            return toResult(cf, /*duplicate*/ true);
        }

        String content = new String(fileBytes, StandardCharsets.UTF_8);
        // Excel's "CSV UTF-8" starts the file with a byte-order mark, which would
        // otherwise glue itself to the first column name and fail the layout match.
        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }
        List<String> header = sniffHeader(content);
        ClaimRowParser parser = parsers.stream()
                .filter(p -> p.handles(header))
                .findFirst()
                .orElseThrow(() -> new UnknownLayoutException(
                        "No parser matches this file's header: " + header));

        List<ParsedRow> rows;
        try {
            rows = parser.parse(new StringReader(content));
        } catch (Exception e) {
            throw new UnknownLayoutException("Could not parse file as " + parser.name() + ": " + e.getMessage());
        }

        // Insert a placeholder claim_file row so every claim_version / claim_row_error
        // has its source_file_id, then UPDATE the counts at the end.
        Long fileId = jdbc.queryForObject(
                "INSERT INTO claim_file (group_id, filename, content_hash, uploaded_by_user_id)"
                        + " VALUES (?, ?, ?, ?) RETURNING id",
                Long.class, groupId, filename, contentHash, uploadedByUserId);

        Map<String, Long> memberIdByExternal = loadMembers(groupId);
        List<PolicyYearRow> policyYears = loadPolicyYears(groupId);

        int loaded = 0, ignored = 0, errored = 0;
        List<IngestResult.RowErrorView> responseErrors = new ArrayList<>();

        for (ParsedRow row : rows) {
            if (row.isError()) {
                // Summary rows ("TRAILER" in TPA One) are ignored, not reported.
                if (row.rowError().startsWith("summary row")) {
                    ignored++;
                } else {
                    recordError(fileId, row.rowNumber(), row.rowError(), row.rawContent(), responseErrors);
                    errored++;
                }
                continue;
            }

            Long memberId = memberIdByExternal.get(row.memberExternalId());
            if (memberId == null) {
                recordError(fileId, row.rowNumber(),
                        memberNotInGroupReason(row.memberExternalId(), group.getExternalId()),
                        row.rawContent(), responseErrors);
                errored++;
                continue;
            }

            Long policyYearId = resolvePolicyYear(policyYears, row.serviceDate());
            String rowHash = sha256Hex(canonicalRowString(row).getBytes(StandardCharsets.UTF_8));
            long claimId = upsertClaim(groupId, row.externalClaimId());

            VersionDecision decision = decideVersion(claimId, row.version(), rowHash);
            switch (decision.outcome()) {
                case INSERT -> {
                    insertClaimVersion(claimId, row, memberId, policyYearId, fileId, rowHash);
                    loaded++;
                }
                case IGNORE_SAME_VALUES, IGNORE_OLDER -> ignored++;
                case ERROR_SAME_VERSION_DIFFERENT_VALUES -> {
                    recordError(fileId, row.rowNumber(),
                            "Version " + row.version() + " of claim " + row.externalClaimId()
                                    + " already loaded with different values",
                            row.rawContent(), responseErrors);
                    errored++;
                }
            }
        }

        jdbc.update("UPDATE claim_file SET row_count_total = ?, row_count_loaded = ?,"
                        + " row_count_ignored = ?, row_count_error = ? WHERE id = ?",
                rows.size(), loaded, ignored, errored, fileId);

        List<FiredAlertView> fired = alertService.fireForFile(fileId);

        log.info("Ingested {} as file id={}: total={}, loaded={}, ignored={}, errored={}, firedAlerts={}",
                filename, fileId, rows.size(), loaded, ignored, errored, fired.size());

        ClaimFile cf = claimFileRepo.findById(fileId)
                .orElseThrow(() -> new IllegalStateException("claim_file row disappeared after insert"));
        return new IngestResult(cf.getId(), cf.getFilename(), cf.getContentHash(), cf.getUploadedAt(),
                cf.getRowCountTotal(), cf.getRowCountLoaded(), cf.getRowCountIgnored(), cf.getRowCountError(),
                false, responseErrors, fired);
    }

    // ----- version decision -------------------------------------------------

    enum VersionOutcome { INSERT, IGNORE_SAME_VALUES, IGNORE_OLDER, ERROR_SAME_VERSION_DIFFERENT_VALUES }

    record VersionDecision(VersionOutcome outcome) {}

    private VersionDecision decideVersion(long claimId, int incomingVersion, String incomingHash) {
        // Rule 6 (same-version collision) wins over rule 5 (older ignored), because
        // same-version-different-values is a data-integrity signal worth surfacing
        // even when a newer version has already arrived.
        List<String> hashAtSameVersion = jdbc.query(
                "SELECT row_hash FROM claim_version WHERE claim_id = ? AND version = ?",
                (rs, i) -> rs.getString(1),
                claimId, incomingVersion);
        if (!hashAtSameVersion.isEmpty()) {
            return new VersionDecision(hashAtSameVersion.get(0).equals(incomingHash)
                    ? VersionOutcome.IGNORE_SAME_VALUES
                    : VersionOutcome.ERROR_SAME_VERSION_DIFFERENT_VALUES);
        }
        Integer maxVersion = jdbc.queryForObject(
                "SELECT MAX(version) FROM claim_version WHERE claim_id = ?",
                Integer.class, claimId);
        if (maxVersion == null || incomingVersion > maxVersion) {
            return new VersionDecision(VersionOutcome.INSERT);
        }
        return new VersionDecision(VersionOutcome.IGNORE_OLDER);
    }

    // ----- DB helpers -------------------------------------------------------

    private Map<String, Long> loadMembers(long groupId) {
        Map<String, Long> map = new LinkedHashMap<>();
        jdbc.query("SELECT external_id, id FROM member WHERE group_id = ?",
                rs -> { map.put(rs.getString(1), rs.getLong(2)); },
                groupId);
        return map;
    }

    /** Error path only: tells "belongs to another group" apart from "doesn't exist". */
    private String memberNotInGroupReason(String memberExternalId, String groupExternalId) {
        List<String> otherGroups = jdbc.queryForList("""
                SELECT g.external_id FROM member m JOIN employer_group g ON g.id = m.group_id
                WHERE m.external_id = ? ORDER BY g.external_id LIMIT 1
                """, String.class, memberExternalId);
        return otherGroups.isEmpty()
                ? "Unknown member " + memberExternalId + " for group " + groupExternalId
                : "Member " + memberExternalId + " belongs to group " + otherGroups.get(0)
                        + ", not " + groupExternalId;
    }

    private List<PolicyYearRow> loadPolicyYears(long groupId) {
        return jdbc.query(
                "SELECT id, start_date, end_date FROM policy_year WHERE group_id = ? ORDER BY start_date",
                (rs, i) -> new PolicyYearRow(
                        rs.getLong("id"),
                        rs.getObject("start_date", LocalDate.class),
                        rs.getObject("end_date", LocalDate.class)),
                groupId);
    }

    private static Long resolvePolicyYear(List<PolicyYearRow> years, LocalDate serviceDate) {
        for (PolicyYearRow py : years) {
            // end_date is inclusive in the data; adjust here if the brief says otherwise.
            if (!serviceDate.isBefore(py.startDate()) && !serviceDate.isAfter(py.endDate())) {
                return py.id();
            }
        }
        return null;
    }

    private long upsertClaim(long groupId, String externalId) {
        // ON CONFLICT DO NOTHING + RETURNING id doesn't return the existing row,
        // so do an INSERT ... ON CONFLICT ... DO UPDATE SET external_id = EXCLUDED.external_id
        // (a no-op update) to always get the id back.
        return jdbc.queryForObject(
                "INSERT INTO claim (group_id, external_id) VALUES (?, ?)"
                        + " ON CONFLICT (group_id, external_id)"
                        + " DO UPDATE SET external_id = EXCLUDED.external_id"
                        + " RETURNING id",
                Long.class, groupId, externalId);
    }

    private void insertClaimVersion(long claimId, ParsedRow row, long memberId, Long policyYearId,
                                    long fileId, String rowHash) {
        jdbc.update(
                "INSERT INTO claim_version"
                        + " (claim_id, version, member_id, service_date, paid_date, amount_cents,"
                        + "  status, is_void, policy_year_id, source_file_id, row_hash)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                claimId, row.version(), memberId, row.serviceDate(), row.paidDate(),
                row.amountCents(), row.status(), row.isVoid(), policyYearId, fileId, rowHash);
    }

    // claim_row_error.reason is VARCHAR(500); reasons quote the bad value, which can be any length.
    private static final int MAX_REASON_LENGTH = 500;

    private void recordError(long fileId, int rowNumber, String reason, String rawContent,
                             List<IngestResult.RowErrorView> responseBuffer) {
        if (reason.length() > MAX_REASON_LENGTH) {
            reason = reason.substring(0, MAX_REASON_LENGTH - 3) + "...";
        }
        jdbc.update(
                "INSERT INTO claim_row_error (source_file_id, row_number, reason, raw_content)"
                        + " VALUES (?, ?, ?, ?)",
                fileId, rowNumber, reason, rawContent);
        if (responseBuffer.size() < maxErrorsInResponse) {
            responseBuffer.add(new IngestResult.RowErrorView(rowNumber, reason, rawContent));
        }
    }

    // ----- parsing / dispatch ----------------------------------------------

    private static List<String> sniffHeader(String content) {
        for (String line : content.split("\\R", -1)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            // Naive split for sniffing only; the actual parsing goes through commons-csv.
            return Arrays.stream(trimmed.split(","))
                    .map(s -> s.trim().replaceAll("^\"|\"$", ""))
                    .toList();
        }
        throw new UnknownLayoutException("File contains no header line");
    }

    private static void validateFilenamePrefix(String filename, String groupExternalId) {
        if (filename == null) {
            return;
        }
        String base = filename.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        int under = base.indexOf('_');
        if (under <= 0) {
            return;
        }
        String prefix = base.substring(0, under);
        if (!prefix.equalsIgnoreCase(groupExternalId)) {
            throw new IllegalArgumentException(
                    "Filename prefix '" + prefix + "' does not match target group '" + groupExternalId + "'");
        }
    }

    private static String canonicalRowString(ParsedRow row) {
        return String.join("|",
                nullSafe(row.externalClaimId()),
                String.valueOf(row.version()),
                nullSafe(row.memberExternalId()),
                row.serviceDate() == null ? "" : row.serviceDate().toString(),
                row.paidDate() == null ? "" : row.paidDate().toString(),
                String.valueOf(row.amountCents()),
                nullSafe(row.status()),
                String.valueOf(row.isVoid()));
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private IngestResult toResult(ClaimFile cf, boolean duplicate) {
        // Duplicate short-circuit: alerts for this file fired on first ingest,
        // and the UNIQUE constraint would make a re-fire a no-op anyway.
        return new IngestResult(cf.getId(), cf.getFilename(), cf.getContentHash(), cf.getUploadedAt(),
                cf.getRowCountTotal(), cf.getRowCountLoaded(), cf.getRowCountIgnored(), cf.getRowCountError(),
                duplicate, List.of(), List.of());
    }

    private record PolicyYearRow(long id, LocalDate startDate, LocalDate endDate) {}
}
