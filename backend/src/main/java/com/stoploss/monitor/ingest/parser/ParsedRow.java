package com.stoploss.monitor.ingest.parser;

import java.time.LocalDate;

import org.apache.commons.csv.CSVRecord;

/**
 * One row from a TPA claims CSV, normalized to the fields the ingest
 * pipeline needs. When the row could not be parsed, {@code rowError}
 * carries the reason and the typed fields are null.
 *
 * <p>{@code rowNumber} is 1-indexed and counts every line in the source
 * file including the header and any comment lines — so analysts can go
 * back to the file and find the offending line by its real line number.
 */
public record ParsedRow(
        int rowNumber,
        String rawContent,
        String externalClaimId,
        Integer version,
        String memberExternalId,
        LocalDate serviceDate,
        LocalDate paidDate,
        Long amountCents,
        String status,
        boolean isVoid,
        String rowError) {

    public boolean isError() {
        return rowError != null;
    }

    public static ParsedRow error(int rowNumber, String rawContent, String reason) {
        return new ParsedRow(rowNumber, rawContent, null, null, null, null, null, null, null, false, reason);
    }

    /** "Unreadable Paid Amount 'N/A'": names the column and the value, not the Java exception. */
    public static String unreadable(CSVRecord rec, String field) {
        // isSet guards short rows: rec.get would throw again here and abort the whole file.
        return rec.isSet(field)
                ? "Unreadable " + field + " '" + rec.get(field) + "'"
                : "Missing " + field;
    }
}
