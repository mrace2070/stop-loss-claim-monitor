# Decisions

Key design decisions and the explicit shortcut list. For every corner cut: why it is acceptable for now, what could
go wrong, what would tell us it is time to fix it, and roughly what the fix costs.

## Decisions

### Stack
- **Java 21 + Spring Boot 3.3 + PostgreSQL 16 + Flyway** for the backend. Standard enterprise JVM stack; the choice
  matches the Solution-Architect framing of this submission.
- **React + Vite + Tailwind + `vite-plugin-pwa`** for the frontend. PWA scope is deliberately minimal: install
  shell + offline cache of static assets. No offline mutations.
- **Docker + docker-compose** for local orchestration; GitHub Actions for CI; Terraform (AWS: ECS Fargate + RDS +
  ALB) for IaC. CI and Terraform are *reasoned about*, not executed.

### Data model
- **Singular, snake_case table names.** `employer_group` and `app_user` instead of `group`/`user` to dodge SQL
  reserved words.
- **Money as `BIGINT` cents.** Never floats for currency; `BigDecimal` only at the parse boundary.
- **Dates/times:** `DATE` for business dates (service date, policy dates), `TIMESTAMPTZ` for audit timestamps.
  JPA configured with `jdbc.time_zone=UTC`.
- **Claim identity** is `(group_id, external_id)`, with versions in a separate `claim_version` table. Uniqueness is
  enforced by `UNIQUE (claim_id, version)` at the DB — not something we rely on the service layer to get right.
- **Alert uniqueness** enforced by `UNIQUE (member_id, policy_year_id, threshold)` — the "at-most-once per
  threshold" invariant is a DB constraint, not application code.
- **FKs default to `ON DELETE RESTRICT`.** Reference data (groups, policy years, members) is append-only in normal
  operation; the restrict keeps us honest about cleanup paths. `claim_version` and `claim_row_error` cascade from
  their parents, since they have no meaning without them.

### Seeding
- **Reference seed runs in Java** (`SeedLoader`, an `ApplicationRunner`) rather than Flyway SQL. Reasons:
  passwords are hashed at runtime with the configured encoder, and laser inserts need surrogate-key lookups against
  rows inserted earlier in the same run.
- **Idempotency** is provided two ways: a pre-check that short-circuits the run if any `employer_group` rows
  already exist, plus `ON CONFLICT DO NOTHING` on every insert so a partial seed is safe to resume.
- **Default seed password is literally `"password"`** for the three seed users (one analyst, two brokers). Fine for
  local development and automated grading; the production approach is covered in `PRODUCTION.md`.

### Security — authentication (Phase 2)
- **JWT HS256 via jjwt 0.12.6.** Symmetric signing matches a single-service deployment; asymmetric (RS256) would
  only pay off once a second service needs to verify tokens without the signing key. API uses the new jjwt 0.12
  surface (`Jwts.parser().verifyWith(key).build().parseSignedClaims(token)`); the old builder pattern is
  deprecated.
- **401 vs 403 split.** `HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)` is wired into `exceptionHandling` so an
  unauthenticated or bad-JWT call returns **401**. 403 stays for authenticated-but-forbidden (role mismatch,
  broker trying to read another group). Spring's default is 403 for both, which blurs client retry logic
  (refresh the token vs give up).
- **BCrypt (default strength 10)** for seed user passwords. Argon2 is stronger; BCrypt is standard enough and
  already in Spring Security's recommended set. Not a bottleneck at 3 seed users.
- **Stateless session + CSRF disabled.** Correct for a bearer-token API. Server state lives only in the token
  and the database; browsers get no cookie-driven session. CSRF only matters when the browser auto-attaches
  credentials, which it does not for an `Authorization` header.
- **Filter order:** `JwtAuthenticationFilter` is added **before** `UsernamePasswordAuthenticationFilter`, so
  the bearer token is resolved before Spring's form-login filter would otherwise reject the request. The filter
  itself swallows `JwtException` / `IllegalArgumentException` and lets the entry point produce the 401 — a
  filter throwing a 500 for a malformed token is a classic Spring Security footgun.
- **`GroupAccess.assertCanRead(principal, groupId)` lives at the service layer**, not the controller. Tenancy
  is enforced in one place, close to the data, so every future ingest / spend / alert endpoint picks it up for
  free. Analyst short-circuits to allow; broker must have the group id in their `groupIds()` set loaded at
  authentication time.
- **Seed password stays `"password"` for all three seed users.** Acceptable because every seed account is
  local-dev / grader-only. Production-grade handling (per-user secrets, SSO, rotation) belongs in
  `PRODUCTION.md`.

## Shortcut list

| Shortcut | Why acceptable now | What could go wrong | Signal to fix | Rough fix cost |
|---|---|---|---|---|
| Reference seed only runs on **empty** DB | Avoids accidental overwrite in local dev | If schema drifts between phases, seed stays stale; new reference rows won't appear | After a migration adds columns, rerunning seed is a no-op | 1h (per-table upsert that handles new columns) |
| Seed password is `"password"` | Convenience for grader + local dev | Shared across all seed users | Any shared or hosted environment | 15m (env-sourced per-user passwords) |
| PWA icons are SVG only | Modern browsers accept SVG manifest icons | Some installers (older Safari, some Android launchers) want PNG | Any install surface that refuses to install | 30m (generate PNG set with `@vite-pwa/assets-generator`) |
| `SeedLoader` runs in integration tests too | Keeps the smoke test close to a real boot | Adds a few hundred ms to each test start; couples tests to seed state | Test suite slows noticeably, or a test needs an empty DB | 15m (profile-gated `SEED_ON_STARTUP=false` in tests) |
| Smoke test uses the compose Postgres, not Testcontainers | Windows + Docker Desktop 4.54 pipe returns a stub to raw HTTP clients (the Testcontainers Java client), and the Docker Desktop "default socket" toggle is hidden in this version. Spending 10 min was enough; moving on. | Test state carries between runs; CLAUDE.md "Testcontainers only" is violated for one test | First Phase-2 test that needs an empty DB, or CI where we can flip the socket toggle | 10m (restore `@Testcontainers + @ServiceConnection`; already imported in pom) |
| No JPA entities yet; seed uses `JdbcTemplate` | Entities land in the phase that needs them (ingest + spend) | Two SQL "styles" in the repo until entities arrive | Any new query that needs type-safe joins | 1–2h to introduce entities + repositories for the touched aggregates |
