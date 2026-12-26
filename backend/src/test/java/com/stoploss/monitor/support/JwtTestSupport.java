package com.stoploss.monitor.support;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;

import com.stoploss.monitor.security.AppUserPrincipal;
import com.stoploss.monitor.security.CustomUserDetailsService;
import com.stoploss.monitor.security.JwtService;

/**
 * Mints real JWTs for seeded users so controller tests exercise the same
 * {@code JwtAuthenticationFilter} path production traffic hits. Reuses
 * {@link CustomUserDetailsService#loadUserByUsername} so the principal
 * (role + groupIds) matches what a real login would produce.
 */
@TestComponent
public class JwtTestSupport {

    @Autowired JwtService jwt;
    @Autowired CustomUserDetailsService users;

    public String bearerFor(String email) {
        AppUserPrincipal principal = users.loadUserByUsername(email);
        return "Bearer " + jwt.create(principal);
    }
}
