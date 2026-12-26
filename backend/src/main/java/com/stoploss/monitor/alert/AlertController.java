package com.stoploss.monitor.alert;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.stoploss.monitor.security.AppUserPrincipal;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AlertController {

    private final AlertService alertService;

    @GetMapping("/groups/{groupId}/alerts")
    public AlertsPage list(
            @PathVariable Long groupId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "25") int size,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return alertService.listForGroup(groupId, parseStatus(status), page, size, principal);
    }

    /** The analyst's queue across every group, newest first. */
    @GetMapping("/alerts")
    @PreAuthorize("hasRole('ANALYST')")
    public AlertsPage listAll(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "25") int size,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return alertService.listAllGroups(parseStatus(status), page, size, principal);
    }

    private static AlertStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return AlertStatus.valueOf(status.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status must be OPEN or ACKNOWLEDGED");
        }
    }

    @PostMapping("/alerts/{id}/acknowledge")
    @PreAuthorize("hasRole('ANALYST')")
    public AlertView acknowledge(
            @PathVariable Long id,
            @Valid @RequestBody AcknowledgeRequest body,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return alertService.acknowledge(id, body.note(), principal);
    }
}
