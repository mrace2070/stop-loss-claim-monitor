package com.stoploss.monitor.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

@Service
public class JwtService {

    private final SecretKey key;
    private final Duration ttl;

    /** The fallback in application.yml. It's public in the repo, so it may only sign demo tokens. */
    static final String PUBLIC_FALLBACK_SECRET = "change-me-in-production-at-least-32-bytes-of-random-material";

    public JwtService(
            @Value("${app.security.jwt.secret}") String secret,
            @Value("${app.security.jwt.expiration-minutes:60}") long minutes,
            @Value("${app.seed.load-on-startup:true}") boolean seedDemoData) {
        // Seeding off means a real deployment. Starting it with a key anyone can read
        // in the repo would let anyone sign an analyst token, so refuse to start.
        if (!seedDemoData && PUBLIC_FALLBACK_SECRET.equals(secret)) {
            throw new IllegalStateException(
                    "JWT_SECRET is not set: refusing to start a non-demo deployment with the public fallback key");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.ttl = Duration.ofMinutes(minutes);
    }

    public String create(AppUserPrincipal principal) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(principal.email())
                .claim("role", principal.role().name())
                .claim("uid", principal.id())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key)
                .compact();
    }

    public Claims parse(String token) {
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }
}
