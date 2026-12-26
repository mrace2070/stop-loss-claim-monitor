package com.stoploss.monitor.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** A deployment that forgot JWT_SECRET must not start with the key published in the repo. */
class JwtSecretGuardTest {

    private static final String REAL_SECRET = "a-real-secret-from-secret-manager-at-least-32-bytes";

    @Test
    void refusesPublicFallbackWhenSeedingIsOff() {
        assertThatThrownBy(() -> new JwtService(JwtService.PUBLIC_FALLBACK_SECRET, 60, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void allowsPublicFallbackForTheSeededLocalDemo() {
        assertThatCode(() -> new JwtService(JwtService.PUBLIC_FALLBACK_SECRET, 60, true))
                .doesNotThrowAnyException();
    }

    @Test
    void allowsARealSecretWithSeedingOff() {
        assertThatCode(() -> new JwtService(REAL_SECRET, 60, false)).doesNotThrowAnyException();
    }

    @Test
    void guardMatchesTheFallbackActuallyInApplicationYml() throws IOException {
        try (InputStream in = new ClassPathResource("application.yml").getInputStream()) {
            String yml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(yml).contains("${JWT_SECRET:" + JwtService.PUBLIC_FALLBACK_SECRET + "}");
        }
    }
}
