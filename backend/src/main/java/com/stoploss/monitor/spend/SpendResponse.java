package com.stoploss.monitor.spend;

import java.util.List;

/**
 * Wrapper for the spend view: the list only contains members with claim
 * activity in the chosen policy year (so a 5 000-member group isn't dragged
 * into every response), plus the group's total member count so the UI can
 * render "N of M members with spend".
 */
public record SpendResponse(
        int memberCountTotal,
        List<SpendRow> rows) {
}
