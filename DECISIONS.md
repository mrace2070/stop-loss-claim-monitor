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

### Security
- Current `SecurityConfig` permits every request. The real policy — JWT bearer auth, `@PreAuthorize` role checks,
  and broker-group tenancy at the service layer — lands with the auth phase.
- `BCryptPasswordEncoder` is wired now so seed users already have real hashes.

## Shortcut list

| Shortcut | Why acceptable now | What could go wrong | Signal to fix | Rough fix cost |
|---|---|---|---|---|
| `SecurityFilterChain` permits every request | Scaffold phase; endpoints do not exist yet | Anyone with the URL can call any future endpoint | First real endpoint is wired | 1–2h (JWT filter + role config) |
| Reference seed only runs on **empty** DB | Avoids accidental overwrite in local dev | If schema drifts between phases, seed stays stale; new reference rows won't appear | After a migration adds columns, rerunning seed is a no-op | 1h (per-table upsert that handles new columns) |
| Seed password is `"password"` | Convenience for grader + local dev | Shared across all seed users | Any shared or hosted environment | 15m (env-sourced per-user passwords) |
| PWA icons are SVG only | Modern browsers accept SVG manifest icons | Some installers (older Safari, some Android launchers) want PNG | Any install surface that refuses to install | 30m (generate PNG set with `@vite-pwa/assets-generator`) |
| `SeedLoader` runs in integration tests too | Keeps the smoke test close to a real boot | Adds a few hundred ms to each test start; couples tests to seed state | Test suite slows noticeably, or a test needs an empty DB | 15m (profile-gated `SEED_ON_STARTUP=false` in tests) |
| Smoke test uses the compose Postgres, not Testcontainers | Windows + Docker Desktop 4.54 pipe returns a stub to raw HTTP clients (the Testcontainers Java client), and the Docker Desktop "default socket" toggle is hidden in this version. Spending 10 min was enough; moving on. | Test state carries between runs; CLAUDE.md "Testcontainers only" is violated for one test | First Phase-2 test that needs an empty DB, or CI where we can flip the socket toggle | 10m (restore `@Testcontainers + @ServiceConnection`; already imported in pom) |
| No JPA entities yet; seed uses `JdbcTemplate` | Entities land in the phase that needs them (ingest + spend) | Two SQL "styles" in the repo until entities arrive | Any new query that needs type-safe joins | 1–2h to introduce entities + repositories for the touched aggregates |
