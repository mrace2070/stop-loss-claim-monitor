package com.stoploss.monitor.support;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Builds TPA-One / TPA-Two CSV bytes in the shape the live parsers consume.
 * Rules under test live in the ingest service, not here — this helper only
 * echoes the on-the-wire format described in the parser javadocs.
 */
public final class CsvFixture {

    private static final DateTimeFormatter TPA1_DATE = DateTimeFormatter.ofPattern("M/d/yyyy");

    private CsvFixture() {}

    public record Row(
            String claimId,
            int version,
            String memberId,
            LocalDate serviceDate,
            LocalDate paidDate,
            String amount, // plain digits + optional "." — no $, no thousands sep
            String status // TPA1: PAID|REVERSED; TPA2: P|V
    ) {}

    public static byte[] tpaOne(List<Row> rows) {
        StringBuilder sb = new StringBuilder(
                "Claim ID,Adj Seq,Member ID,Service Date,Paid Date,Paid Amount,Status,Diagnosis Code\n");
        for (Row r : rows) {
            sb.append(r.claimId).append(',')
                    .append(r.version).append(',')
                    .append(r.memberId).append(',')
                    .append(TPA1_DATE.format(r.serviceDate)).append(',')
                    .append(r.paidDate == null ? "" : TPA1_DATE.format(r.paidDate)).append(',')
                    .append(r.amount).append(',')
                    .append(r.status).append(',')
                    .append("Z00.00\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] tpaTwo(List<Row> rows) {
        StringBuilder sb = new StringBuilder(
                "claim_number,version,member,dos,paid_dt,amount,claim_status\n");
        for (Row r : rows) {
            sb.append(r.claimId).append(',')
                    .append(r.version).append(',')
                    .append(r.memberId).append(',')
                    .append(r.serviceDate.toString()).append(',')
                    .append(r.paidDate == null ? "" : r.paidDate.toString()).append(',')
                    .append('$').append(r.amount).append(',')
                    .append(r.status).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
}
