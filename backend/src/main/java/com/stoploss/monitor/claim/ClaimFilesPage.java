package com.stoploss.monitor.claim;

import java.util.List;

import com.stoploss.monitor.ingest.ClaimFileController.ClaimFileView;

public record ClaimFilesPage(
        List<ClaimFileView> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {
}
