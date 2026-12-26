package com.stoploss.monitor.ingest.parser;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Bad rows name the column and value, and a short row is reported instead of failing the file. */
class ParserErrorMessageTest {

    private static final String TPA1_HEADER =
            "Claim ID,Adj Seq,Member ID,Service Date,Paid Date,Paid Amount,Status,Diagnosis Code\n";

    @Test
    void tpaOneNamesTheUnreadableColumnAndValue() throws IOException {
        List<ParsedRow> rows = new TpaOneParser().parse(new StringReader(TPA1_HEADER
                + "101995,0,A-0030,05/02/2026,05/12/2026,N/A,PAID,Z00.00\n"
                + "101996,0,A-0030,13/45/2026,05/12/2026,10.00,PAID,Z00.00\n"));

        assertThat(rows).extracting(ParsedRow::rowError).containsExactly(
                "Unreadable Paid Amount 'N/A'",
                "Unreadable Service Date '13/45/2026'");
    }

    @Test
    void shortRowIsReportedAndTheRestOfTheFileStillParses() throws IOException {
        List<ParsedRow> rows = new TpaOneParser().parse(new StringReader(TPA1_HEADER
                + "101997,0,A-0030\n"
                + "101998,0,A-0030,05/02/2026,05/12/2026,10.00,PAID,Z00.00\n"));

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).rowError()).isEqualTo("Missing Service Date");
        assertThat(rows.get(1).isError()).isFalse();
    }

    @Test
    void tpaTwoNamesTheUnreadableColumnAndValue() throws IOException {
        List<ParsedRow> rows = new TpaTwoParser().parse(new StringReader(
                "claim_number,version,member,dos,paid_dt,amount,claim_status\n"
                        + "7700999,one,B-0001,2026-05-01,2026-05-18,$12.00,P\n"));

        assertThat(rows).extracting(ParsedRow::rowError).containsExactly("Unreadable version 'one'");
    }
}
