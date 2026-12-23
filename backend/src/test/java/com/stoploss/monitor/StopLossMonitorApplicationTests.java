package com.stoploss.monitor;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Smoke test: the Spring context starts, Flyway migrates, and the
 * SeedLoader runs against a real Postgres.
 *
 * shortcut: uses the Postgres from `docker compose up -d postgres`
 * instead of Testcontainers, because on this Windows + Docker Desktop
 * 4.54 setup the daemon pipe returns a stub response to raw HTTP
 * clients like the Testcontainers Java client, with no obvious UI
 * toggle to flip. Swap back to @Testcontainers + @ServiceConnection
 * once that path is unblocked (CI, or another dev machine).
 */
@SpringBootTest
class StopLossMonitorApplicationTests {

    @Test
    void contextLoads() {
        // Intentionally empty: success is loading the context without error.
    }
}
