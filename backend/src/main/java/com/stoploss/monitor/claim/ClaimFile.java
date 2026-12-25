package com.stoploss.monitor.claim;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * One uploaded claim file. Rows are in {@code claim_version} and
 * {@code claim_row_error}, joined by {@code source_file_id}.
 */
@Entity
@Table(name = "claim_file")
@Getter
public class ClaimFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Column(name = "filename", nullable = false)
    private String filename;

    @Column(name = "content_hash", nullable = false, unique = true)
    private String contentHash;

    @Column(name = "uploaded_by_user_id")
    private Long uploadedByUserId;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    @Column(name = "row_count_total", nullable = false)
    private int rowCountTotal;

    @Column(name = "row_count_loaded", nullable = false)
    private int rowCountLoaded;

    @Column(name = "row_count_ignored", nullable = false)
    private int rowCountIgnored;

    @Column(name = "row_count_error", nullable = false)
    private int rowCountError;
}
