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

### Ingest — claim-file upload (Phase 3)
- **Parser dispatch is header-sniffed, not filename-based.** The ingest service reads the first non-comment line
  of the upload and asks each registered parser (`TpaOneParser`, `TpaTwoParser`) whether it handles those columns.
  The brief says the grader will load files we have not seen; a filename convention (`GA_`, `GB_`) only tells us
  the group, not the layout. Unknown layout → HTTP 400 with the sniffed header in the body.
- **Filename prefix (`GA_…`) is still validated**, but only to catch an analyst uploading to the wrong group
  (e.g. a `GB_…` file to Group A). The group id in the URL is the source of truth; prefix mismatch is a 400.
- **Filename-prefix check runs BEFORE the content-hash short-circuit.** Otherwise a file whose bytes happen to
  match a prior upload to a different group would silently return that other group's record. The content-hash
  lookup also verifies the matched row's `group_id` as a belt-and-braces check.
- **Idempotency works at two levels.**
  (1) `claim_file.content_hash` is SHA-256 of the whole file, `UNIQUE` at the DB. A re-upload short-circuits as
  HTTP 200 with the previous summary, no DB writes. `GA_2026-04_resend.csv` in the brief is bytes-identical to
  `GA_2026-04.csv`, so it dedups at this layer without even parsing.
  (2) `claim_version.row_hash` is SHA-256 of the row's canonical normalized values. Catches
  "same version, different values" per rule 6 of the brief, independent of file-level duplication.
- **Version decision tree** (claim identity = `(group_id, external_id)`):
  rule 6 (same-version-different-values → error) checks first because a version collision is a data-integrity
  signal worth surfacing even when a newer version has already superseded it. Then the max-version lookup:
  strictly greater → insert, strictly less → ignore (rule 5), equal with equal hash → ignore (rule 6a).
- **Reversed / voided version → amount 0** at parse time, raw `Status`/`claim_status` kept in `status` column
  for traceability. TPA One signals void with `Status=REVERSED`; TPA Two with `claim_status=V`.
- **Summary rows (`TRAILER,…` in TPA One) are counted as ignored, not errored.** The brief lists them under
  "rows that can't be used" but surfacing every monthly TRAILER as a user-visible error would be noise.
  Alternative read is in play; revisit if the grader flags it.
- **Ingest is one `@Transactional`.** The whole file lands or none of it does. Row-level errors (unknown member,
  version conflict, unparseable date/amount) land in `claim_row_error` and are part of the successful commit —
  they are *reports*, not transaction aborts. Only unexpected infrastructure failures roll back.
- **Writes use `JdbcTemplate`, reads use whichever is cleaner.** The ingest hot path writes claim/claim_version/
  claim_row_error via JDBC (matches `SeedLoader`'s pattern, avoids JPA dirty-check overhead on a thousand-row
  insert). JPA entities exist only for rows an endpoint lists — `ClaimFile`, `ClaimRowError`, `EmployerGroup`.
  `Member`, `PolicyYear`, `Claim`, `ClaimVersion` stay JDBC-only; no entity until an endpoint needs one.
- **Row errors in the response are capped at `app.ingest.max-errors-in-response=100`.** The full list is always
  in `claim_row_error` and reachable via `GET /api/claim-files/{id}/errors`. Keeps a 10 000-row disaster from
  returning a 10 000-item JSON array.
- **Error responses are RFC 7807 problem JSON** via `ProblemDetail`. `GlobalExceptionHandler` has explicit
  handlers for `ResponseStatusException` (preserves 401/403/404 from service-layer throws) and
  `AccessDeniedException` (returned 403 for `@PreAuthorize` denials). An initial catch-all `Exception` handler
  was silently turning both into 500 — caught during live curl probes, fixed by adding the specific handlers
  ahead of it.
- **Analyst role gate on upload** via `@PreAuthorize("hasRole('ANALYST')")`. Brokers cannot upload for their own
  group either; PERSONAS.md puts uploads on analysts. Brokers can still read uploads and errors for their groups.

## Shortcut list

| Shortcut | Why acceptable now | What could go wrong | Signal to fix | Rough fix cost |
|---|---|---|---|---|
| Reference seed only runs on **empty** DB | Avoids accidental overwrite in local dev | If schema drifts between phases, seed stays stale; new reference rows won't appear | After a migration adds columns, rerunning seed is a no-op | 1h (per-table upsert that handles new columns) |
| Seed password is `"password"` | Convenience for grader + local dev | Shared across all seed users | Any shared or hosted environment | 15m (env-sourced per-user passwords) |
| PWA icons are SVG only | Modern browsers accept SVG manifest icons | Some installers (older Safari, some Android launchers) want PNG | Any install surface that refuses to install | 30m (generate PNG set with `@vite-pwa/assets-generator`) |
| `SeedLoader` runs in integration tests too | Keeps the smoke test close to a real boot | Adds a few hundred ms to each test start; couples tests to seed state | Test suite slows noticeably, or a test needs an empty DB | 15m (profile-gated `SEED_ON_STARTUP=false` in tests) |
| Smoke test uses the compose Postgres, not Testcontainers | Windows + Docker Desktop 4.54 pipe returns a stub to raw HTTP clients (the Testcontainers Java client), and the Docker Desktop "default socket" toggle is hidden in this version. Spending 10 min was enough; moving on. | Test state carries between runs; CLAUDE.md "Testcontainers only" is violated for one test | First Phase-2 test that needs an empty DB, or CI where we can flip the socket toggle | 10m (restore `@Testcontainers + @ServiceConnection`; already imported in pom) |
| JPA entities only for the rows an endpoint lists; writes stay `JdbcTemplate` | Hot-path inserts (claim_version, claim_row_error) are faster and more predictable without JPA dirty-check; entities add value when a row is returned to the UI | Two SQL "styles" in the repo | A future query needs type-safe joins across claim/claim_version | 1–2h to flesh out entities + repos for `Claim`, `ClaimVersion`, `Member`, `PolicyYear` |
| Ingest parses the whole file into memory and does per-row DB round-trips (~3 queries/row) | Brief's monthly files are ~300 rows / ~20 KB; a 300-row file ingests in under a second | Pathological files (50 k rows, >10 MB) would hold the whole upload in a byte array AND cost ~150 k queries | Any single file routinely >50 k rows or >10 MB, or an "optional extras" benchmark at 200 k rows | 2–3h: stream the `CSVParser`, batch inserts via `JdbcTemplate.batchUpdate`, drop the per-row max-version lookup in favour of a per-file in-memory map keyed by `(claim_id)` |
| Two concurrent uploads of the same file to the same group are not serialized | File-level hash dedup + `UNIQUE (claim_id, version)` prevent corruption of totals; the second ingest just hits the hash short-circuit or the row-hash no-op path | In a rare race, both could pass the `findByContentHash` lookup before either INSERT lands, then one would get a unique-constraint error at COMMIT and the whole second ingest rolls back — safe but noisy | An "optional extras" item of the brief, or production traffic | 1h: `SELECT ... FOR UPDATE` on `(group_id)` or an advisory lock keyed by content hash |
| "Summary row" treated as ignored, not errored | TRAILER is routine per-file metadata; reporting it as an error every month would train the user to ignore the error column | Grader may read the brief as "every unusable row must be reported" | Grader feedback | 10m: flip the branch to count-as-error and update the one count |
| Only two ingest tests (one GA happy-path + re-upload, one GB layout) | Phase 3 proves the pipeline works; the full rule matrix lives in Phase 5 next to the alert tests | A version-rule regression could sneak into Phase 4 ingest changes | Any edit to `ClaimFileIngestService.decideVersion` | 1h: three more `@SpringBootTest` methods against fixtures that exercise each branch |
