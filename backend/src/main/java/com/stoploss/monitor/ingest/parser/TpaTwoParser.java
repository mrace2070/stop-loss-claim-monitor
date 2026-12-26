package com.stoploss.monitor.ingest.parser;

import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Parser for TPA Two's layout.
 *
 * <p>Header (lowercase, underscores):
 * {@code claim_number, version, member, dos, paid_dt, amount, claim_status}.
 *
 * <p>Conventions seen in the real data:
 * <ul>
 *   <li>First line may be a comment like {@code # TPA Two claims extract, generated 2026-05-02};
 *       commons-csv is configured to skip any line starting with {@code #}.
 *   <li>Dates are ISO {@code yyyy-MM-dd}.
 *   <li>Amounts carry a leading {@code $}, no thousands separators.
 *   <li>{@code claim_status} is {@code P} (paid) or {@code V} (void); void means
 *       this version now pays $0.
 *   <li>Member ids may have surrounding whitespace ({@code " B-0179 "}) and are trimmed.
 * </ul>
 */
public class TpaTwoParser implements ClaimRowParser {

    private static final Set<String> REQUIRED_COLUMNS = Set.of(
            "claim_number", "version", "member", "dos", "paid_dt", "amount", "claim_status");

    @Override
    public String name() {
        return "TPA Two";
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
                .setCommentMarker('#')
                .setTrim(true)
                .build()
                .parse(reader)) {

            for (CSVRecord rec : parser) {
                // The record number skips '#' comment lines; the line number is what the analyst's editor shows.
                int rowNumber = (int) parser.getCurrentLineNumber();
                String raw = rec.toString();

                // Names the column being read, so a bad row says which value was wrong.
                String field = "claim_number";
                try {
                    String claimId = rec.get(field).trim();
                    field = "version";
                    int version = Integer.parseInt(rec.get(field).trim());
                    field = "member";
                    String memberId = rec.get(field).trim();
                    field = "dos";
                    LocalDate serviceDate = LocalDate.parse(rec.get(field).trim());
                    field = "paid_dt";
                    LocalDate paidDate = parseOptionalIsoDate(rec.get(field));
                    field = "amount";
                    long amountCents = parseAmountCents(rec.get(field));
                    field = "claim_status";
                    String status = rec.get(field).trim();
                    // An unseen status is reported as a bad row, never guessed as paid.
                    if (!"P".equalsIgnoreCase(status) && !"V".equalsIgnoreCase(status)) {
                        throw new IllegalArgumentException("unknown status");
                    }
                    boolean isVoid = "V".equalsIgnoreCase(status);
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

    static LocalDate parseOptionalIsoDate(String s) {
        return (s == null || s.isBlank()) ? null : LocalDate.parse(s.trim());
    }
}
