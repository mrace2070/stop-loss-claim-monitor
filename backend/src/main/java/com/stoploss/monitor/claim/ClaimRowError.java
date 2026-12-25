package com.stoploss.monitor.claim;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

@Entity
@Table(name = "claim_row_error")
@Getter
public class ClaimRowError {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "source_file_id", nullable = false)
    private Long sourceFileId;

    @Column(name = "row_number", nullable = false)
    private int rowNumber;

    @Column(name = "reason", nullable = false)
    private String reason;

    @Column(name = "raw_content")
    private String rawContent;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
