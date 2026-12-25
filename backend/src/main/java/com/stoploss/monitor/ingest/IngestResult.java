package com.stoploss.monitor.ingest;

import java.time.Instant;
import java.util.List;

import com.stoploss.monitor.alert.FiredAlertView;

/**
 * Result of ingesting one claims CSV. Returned to the UI from a fresh upload
 * and from a duplicate-file short-circuit (same shape so the UI renders either
 * identically). {@code firedAlerts} carries any 50/75/100 thresholds crossed
 * by this upload; on a duplicate short-circuit the list is empty because the
 * file's alerts already fired on the first ingest.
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
        List<RowErrorView> errors,
        List<FiredAlertView> firedAlerts) {

    public record RowErrorView(int rowNumber, String reason, String rawContent) {}
}
