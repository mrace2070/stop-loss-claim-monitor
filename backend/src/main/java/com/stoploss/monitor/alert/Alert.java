package com.stoploss.monitor.alert;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * One alert row. Lifecycle is OPEN → ACKNOWLEDGED, enforced by the DB CHECK.
 * At most one row per (member, policy_year, threshold) — enforced by the UNIQUE.
 */
@Entity
@Table(name = "alert")
@Getter
public class Alert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(name = "policy_year_id", nullable = false)
    private Long policyYearId;

    @Column(name = "threshold", nullable = false)
    private int threshold;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    @Setter
    private AlertStatus status;

    @Column(name = "spend_cents_at_fire", nullable = false)
    private long spendCentsAtFire;

    @Column(name = "deductible_cents_at_fire", nullable = false)
    private long deductibleCentsAtFire;

    @Column(name = "fired_at", nullable = false)
    private Instant firedAt;

    @Column(name = "acknowledged_by_user_id")
    @Setter
    private Long acknowledgedByUserId;

    @Column(name = "acknowledged_at")
    @Setter
    private Instant acknowledgedAt;

    @Column(name = "note")
    @Setter
    private String note;
}
