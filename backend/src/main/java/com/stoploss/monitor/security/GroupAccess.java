package com.stoploss.monitor.security;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import com.stoploss.monitor.user.UserRole;

/**
 * Service-layer tenancy check. Call this from every read/write endpoint
 * that returns data for a specific group; it short-circuits analysts and
 * enforces broker group membership.
 *
 * <p>Deliberately not a static utility so the check can be mocked in
 * tests and extended (audit log, metric) without rewriting call sites.
 */
@Component
public class GroupAccess {

    public void assertCanRead(AppUserPrincipal principal, Long groupId) {
        if (principal.role() == UserRole.ANALYST) {
            return;
        }
        if (groupId == null || !principal.groupIds().contains(groupId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed for this group");
        }
    }
}
