package com.stoploss.monitor.ingest;

import java.io.IOException;
import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.stoploss.monitor.claim.ClaimFile;
import com.stoploss.monitor.claim.ClaimFileRepository;
import com.stoploss.monitor.claim.ClaimFilesPage;
import com.stoploss.monitor.claim.ClaimRowError;
import com.stoploss.monitor.claim.ClaimRowErrorRepository;
import com.stoploss.monitor.security.AppUserPrincipal;
import com.stoploss.monitor.security.GroupAccess;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ClaimFileController {

    private static final int MAX_PAGE_SIZE = 100;

    private final ClaimFileIngestService ingestService;
    private final ClaimFileRepository claimFileRepo;
    private final ClaimRowErrorRepository rowErrorRepo;
    private final GroupAccess groupAccess;

    @PostMapping("/groups/{groupId}/claim-files")
    @PreAuthorize("hasRole('ANALYST')")
    public ResponseEntity<IngestResult> upload(
            @PathVariable Long groupId,
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AppUserPrincipal principal) {

        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "file is required");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "could not read upload: " + e.getMessage());
        }
        IngestResult result = ingestService.ingest(groupId, file.getOriginalFilename(), bytes, principal.id());
        HttpStatus status = result.duplicateOfPriorUpload() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(result);
    }

    @GetMapping("/groups/{groupId}/claim-files")
    public ClaimFilesPage listByGroup(
            @PathVariable Long groupId,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "25") int size,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        groupAccess.assertCanRead(principal, groupId);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.max(page, 0);
        Page<ClaimFile> p = claimFileRepo.findByGroupId(groupId,
                PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "uploadedAt", "id")));
        return new ClaimFilesPage(
                p.getContent().stream().map(ClaimFileView::of).toList(),
                p.getNumber(),
                p.getSize(),
                p.getTotalElements(),
                p.getTotalPages());
    }

    @GetMapping("/claim-files/{id}/errors")
    public List<ErrorView> listErrors(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        ClaimFile cf = claimFileRepo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "claim file not found"));
        groupAccess.assertCanRead(principal, cf.getGroupId());
        return rowErrorRepo.findBySourceFileIdOrderByRowNumberAsc(id).stream()
                .map(e -> new ErrorView(e.getRowNumber(), e.getReason(), e.getRawContent()))
                .toList();
    }

    public record ClaimFileView(
            Long id, Long groupId, String filename, String contentHash,
            String uploadedAt, int rowCountTotal, int rowCountLoaded,
            int rowCountIgnored, int rowCountError) {

        static ClaimFileView of(ClaimFile cf) {
            return new ClaimFileView(
                    cf.getId(), cf.getGroupId(), cf.getFilename(), cf.getContentHash(),
                    cf.getUploadedAt() == null ? null : cf.getUploadedAt().toString(),
                    cf.getRowCountTotal(), cf.getRowCountLoaded(),
                    cf.getRowCountIgnored(), cf.getRowCountError());
        }
    }

    public record ErrorView(int rowNumber, String reason, String rawContent) {}
}
