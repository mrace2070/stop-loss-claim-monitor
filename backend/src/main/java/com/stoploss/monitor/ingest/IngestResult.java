package com.stoploss.monitor.ingest;

import java.time.Instant;
import java.util.List;

/**
 * Result of ingesting one claims CSV. Returned to the UI from a fresh upload
 * and from a duplicate-file short-circuit (same shape so the UI renders either
 * identically).
 */
public record IngestResult(
        Long fileId,
        String filename,
        String contentHash,
        Instant uploadedAt,
        int rowCountTotal,
        int rowCountLoaded,
        int rowCountIgnored,
        int rowCountError,
        boolean duplicateOfPriorUpload,
        List<RowErrorView> errors) {

    public record RowErrorView(int rowNumber, String reason, String rawContent) {}
}
