package com.stoploss.monitor.ingest.parser;

import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Parser for TPA One's layout.
 *
 * <p>Header (case-sensitive):
 * {@code Claim ID, Adj Seq, Member ID, Service Date, Paid Date, Paid Amount, Status, Diagnosis Code}.
 *
 * <p>Conventions seen in the real data:
 * <ul>
 *   <li>Dates are {@code MM/dd/yyyy}.
 *   <li>Amounts may be plain ({@code 790.68}) or quoted with thousands separators
 *       ({@code "14,455.00"}).
 *   <li>{@code Status} is {@code PAID} or {@code REVERSED}; a reversed row means
 *       this version now pays $0 regardless of the row amount.
 *   <li>Summary rows look like {@code TRAILER,221,,,,"272,718.78",,} and are skipped
 *       as "ignored", not as errors.
 * </ul>
 */
public class TpaOneParser implements ClaimRowParser {

    // STRICT reports 02/30/2026 instead of quietly moving it to 02/28; STRICT needs uuuu, not yyyy.
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("M/d/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> REQUIRED_COLUMNS = Set.of(
            "Claim ID", "Adj Seq", "Member ID", "Service Date", "Paid Date", "Paid Amount", "Status");

    @Override
    public String name() {
        return "TPA One";
    }

    @Override
    public boolean handles(List<String> headerColumns) {
        return headerColumns.containsAll(REQUIRED_COLUMNS);
    }

    @Override
    public List<ParsedRow> parse(Reader reader) throws IOException {
        List<ParsedRow> rows = new ArrayList<>();
        try (CSVParser parser = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .build()
                .parse(reader)) {

            for (CSVRecord rec : parser) {
                // commons-csv row number is 0-indexed over records; +2 so the user sees
                // the line number in their editor (1 is the header).
                int rowNumber = (int) rec.getRecordNumber() + 1;
                String raw = rec.toString();

                String claimId = rec.get("Claim ID");
                if ("TRAILER".equalsIgnoreCase(claimId)) {
                    // Totals row — skip silently as ignored, not an error.
                    rows.add(ParsedRow.error(rowNumber, raw, "summary row (skipped)"));
                    continue;
                }

                // Names the column being read, so a bad row says which value was wrong.
                String field = "Adj Seq";
                try {
                    int version = Integer.parseInt(rec.get(field).trim());
                    field = "Member ID";
                    String memberId = rec.get(field).trim();
                    field = "Service Date";
                    LocalDate serviceDate = LocalDate.parse(rec.get(field).trim(), DATE);
                    field = "Paid Date";
                    LocalDate paidDate = parseOptionalDate(rec.get(field));
                    field = "Paid Amount";
                    long amountCents = parseAmountCents(rec.get(field));
                    field = "Status";
                    String status = rec.get(field).trim();
                    // An unseen status (VOID, DENIED...) is reported as a bad row, never guessed as paid.
                    if (!"PAID".equalsIgnoreCase(status) && !"REVERSED".equalsIgnoreCase(status)) {
                        throw new IllegalArgumentException("unknown status");
                    }
                    boolean isVoid = "REVERSED".equalsIgnoreCase(status);
                    long effectiveAmount = isVoid ? 0L : amountCents;

                    rows.add(new ParsedRow(rowNumber, raw, claimId, version, memberId,
                            serviceDate, paidDate, effectiveAmount, status, isVoid, null));
                } catch (RuntimeException e) {
                    rows.add(ParsedRow.error(rowNumber, raw, ParsedRow.unreadable(rec, field)));
                }
            }
        }
        return rows;
    }

    static long parseAmountCents(String raw) {
        String cleaned = raw.replace(",", "").replace("$", "").trim();
        return new BigDecimal(cleaned)
                .movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    static LocalDate parseOptionalDate(String s) {
        return (s == null || s.isBlank()) ? null : LocalDate.parse(s.trim(), DATE);
    }
}
