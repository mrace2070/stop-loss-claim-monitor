package com.stoploss.monitor.claim;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ClaimRowErrorRepository extends JpaRepository<ClaimRowError, Long> {
    List<ClaimRowError> findBySourceFileIdOrderByRowNumberAsc(Long sourceFileId);
}
