package com.stoploss.monitor.spend;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.stoploss.monitor.security.AppUserPrincipal;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class SpendController {

    private final SpendService spendService;

    @GetMapping("/groups/{groupId}/spend")
    public SpendResponse spend(
            @PathVariable Long groupId,
            @RequestParam("policyYearId") Long policyYearId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return spendService.spendForGroupYear(groupId, policyYearId, principal);
    }
}
