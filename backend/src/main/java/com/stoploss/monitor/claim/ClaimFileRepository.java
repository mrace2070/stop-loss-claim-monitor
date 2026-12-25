package com.stoploss.monitor.claim;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClaimFileRepository extends JpaRepository<ClaimFile, Long> {
    List<ClaimFile> findByGroupIdOrderByUploadedAtDesc(Long groupId);

    Page<ClaimFile> findByGroupId(Long groupId, Pageable pageable);

    Optional<ClaimFile> findByContentHash(String contentHash);
}
