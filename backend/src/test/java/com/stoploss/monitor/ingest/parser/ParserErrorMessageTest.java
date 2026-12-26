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

    @Test
    void impossibleDateIsReportedNotMovedToARealOne() throws IOException {
        List<ParsedRow> rows = new TpaOneParser().parse(new StringReader(TPA1_HEADER
                + "101999,0,A-0030,02/30/2026,03/05/2026,10.00,PAID,Z00.00\n"
                + "102000,0,A-0030,2/28/2026,3/5/2026,10.00,PAID,Z00.00\n"));

        assertThat(rows.get(0).rowError()).isEqualTo("Unreadable Service Date '02/30/2026'");
        assertThat(rows.get(1).isError()).isFalse();
    }

    @Test
    void unknownStatusIsReportedNotCountedAsPaid() throws IOException {
        List<ParsedRow> one = new TpaOneParser().parse(new StringReader(TPA1_HEADER
                + "102001,0,A-0030,03/01/2026,03/05/2026,\"60,000.00\",VOID,Z00.00\n"
                + "102002,0,A-0030,03/01/2026,03/05/2026,10.00,reversed,Z00.00\n"));
        List<ParsedRow> two = new TpaTwoParser().parse(new StringReader(
                "claim_number,version,member,dos,paid_dt,amount,claim_status\n"
                        + "7701000,1,B-0001,2026-05-01,2026-05-18,$12.00,D\n"));

        assertThat(one.get(0).rowError()).isEqualTo("Unreadable Status 'VOID'");
        assertThat(one.get(1).isVoid()).isTrue();
        assertThat(two).extracting(ParsedRow::rowError).containsExactly("Unreadable claim_status 'D'");
    }

    @Test
    void tpaTwoRowNumberIsTheFileLineCountingTheCommentLine() throws IOException {
        List<ParsedRow> rows = new TpaTwoParser().parse(new StringReader(
                "# TPA Two claims extract, generated 2026-05-02\n"
                        + "claim_number,version,member,dos,paid_dt,amount,claim_status\n"
                        + "7701001,1,B-0001,2026-05-01,2026-05-18,$12.00,P\n"
                        + "7701002,1,B-0001,2026-05-01,2026-05-18,$12.00,P"));

        assertThat(rows).extracting(ParsedRow::rowNumber).containsExactly(3, 4);
    }
}
