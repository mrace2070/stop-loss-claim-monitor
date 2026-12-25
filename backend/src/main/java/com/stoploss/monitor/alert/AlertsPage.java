package com.stoploss.monitor.alert;

import java.util.List;

/**
 * Paginated alert listing. Mirrors {@code MembersPage} / Spring Data's
 * {@code Page} shape so the UI uses one pagination pattern everywhere.
 */
public record AlertsPage(
        List<AlertView> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {
}
