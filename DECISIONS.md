# Decisions

Key design decisions and the explicit shortcut list. For every corner cut: why it is acceptable for now, what could
go wrong, what would tell us it is time to fix it, and roughly what the fix costs.

## Decisions

### Stack
- **Java 21 + Spring Boot 3.5 + PostgreSQL 16 + Flyway** for the backend. Standard enterprise JVM stack; the choice
  matches the Solution-Architect framing of this submission.
- **React + Vite + Tailwind + `vite-plugin-pwa`** for the frontend. PWA scope is deliberately minimal: install
  shell + offline cache of static assets. No offline mutations.
- **Docker + docker-compose** for local orchestration; GitHub Actions for CI; Terraform (GCP: Cloud Run + Cloud SQL
  Postgres + Secret Manager) for IaC. Terraform is validated in CI but never applied. The target was AWS until
  Phase 6; see "Infrastructure (Phase 6)" for why it moved.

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

### Spend + alerts (Phase 4)
- **Pure-logic classes for the arithmetic.** `SpendCalculator` and `AlertEvaluator` are
  final classes with static methods and no Spring annotations, matching CLAUDE.md's
  "pure business logic as plain classes… trivially unit-testable". The services inject
  nothing to test them.
- **No materialised `member_year_spend` table.** Spend is recomputed via a
  `WITH latest AS (…)` CTE on every read of `/spend` or when alerts fire. The data
  volume (hundreds of claim versions per group-year) makes the query cheap and a
  denormalised table would need its own invalidation on every version insert — a
  class of bug the DB engine is better placed to avoid. A materialised view belongs
  in `PRODUCTION.md` when volume grows.
- **Laser override resolved in SQL, not Java.** The spend SQL does
  `COALESCE(laser.specific_deductible_cents, policy_year.specific_deductible_cents)`
  and surfaces `laser_applied` so the UI can badge the row. Keeping the override in
  one place (the query) means a Java helper cannot drift from what the alert firing
  path does.
- **Alert firing runs inside the ingest `@Transactional`.** `AlertService.fireForFile`
  is called from `ClaimFileIngestService.ingest` right before the result is built,
  reusing the propagated transaction. If alert firing throws, the whole file rolls
  back and the re-upload path (hash dedup) replays safely because no `claim_file`
  row persisted. Separating into a second transaction would risk a committed file
  with no alerts — a state the next upload could not repair without clearing the hash.
- **The "at-most-once per threshold" rule is a DB constraint**
  (`UNIQUE (member_id, policy_year_id, threshold)`), not a Java flag. `fireFor` reads
  the already-fired thresholds and skips them, then uses `INSERT … ON CONFLICT DO
  NOTHING RETURNING id` as a second belt against a race. "Spend drops then rises"
  never re-fires because the row is still in the table.
- **Multiple thresholds in one upload each produce a row.** The brief: "A single
  file may cross several thresholds; fire one alert per crossed threshold."
  `AlertEvaluator.thresholdsToFire` returns all non-already-fired thresholds; the
  loop inserts one row per threshold.
- **Duplicate-upload short-circuit returns empty `firedAlerts`.** The alerts for
  that file fired on the first ingest; re-firing would be a UNIQUE-constraint no-op
  anyway, but skipping the work makes the intent explicit and the response honest.
- **`AlertService.acknowledge` demands a non-empty note** via bean validation on
  the request body (`@NotBlank`). The acknowledge step is the audit-worthy one, and
  an empty note defeats the point of having the column.
- **Acknowledge is analyst-only at the controller** (`@PreAuthorize("hasRole('ANALYST')")`),
  with a service-layer tenancy check as defence in depth. A broker hitting the
  endpoint gets 403 from Spring; the service never runs.
- **Policy year listing stays JdbcTemplate-only.** No other code path needs a
  `PolicyYear` JPA entity yet; adding one just for a dropdown is premature.
- **Spend endpoint verifies the policy year belongs to the group.** A probe like
  `GET /api/groups/{myGroupId}/spend?policyYearId={otherGroupsYear}` returns 404,
  not an empty table, so another group's policy_year ids cannot be enumerated via
  the spend endpoint.
- **Spend rows are driven by `claim_version`, not `member`.** The spend query
  starts from `claim_version` and inner-joins member/policy_year, so only members
  with activity in the chosen year come back. Response size scales with claim
  activity, not group size — a 5 000-member group with 40 claimants returns 40
  rows, not 5 000. A reversed-to-zero claim still has a `claim_version` row and
  still appears (`is_void=true`, sums to $0), so it is visibly accounted for.
  The response wraps the list in a `SpendResponse` with `memberCountTotal` so the
  UI can show "N of M members with spend" and the "full membership" signal is
  not lost. The full member list for a group is its own endpoint:
  `GET /api/groups/{groupId}/members`.

### Scale fixes — follow-up pass (Phase 4.1)

A fresh audit on the Phase-4 code flagged five risks that would bite at 10 000+
members. All five are now fixed; the rows below record the final choices so
they do not get undone during Phase 5 refactors.

- **`WITH latest` CTE is scoped to one group.** The previous version was
  `SELECT claim_id, MAX(version) FROM claim_version GROUP BY claim_id` with no
  tenant filter — it built the latest-version map across every group on every
  spend read and every alert-firing pair. Now both `SpendService` and
  `AlertService.loadTouchedPairs` filter by `claim.group_id` inside the CTE.
  With millions of rows globally, this is the difference between "scans the
  whole fact table" and "scans one group's slice".
- **Alert firing is now one aggregate SQL per upload, not N+1.** Previously
  `fireForFile` ran three queries (`currentSpend`, `applicableDeductible`,
  `alreadyFiredThresholds`) **per touched (member, policy_year) pair**. A file
  that touches 1 000 members = 3 000 round-trips, each with its own full-table
  CTE scan. Now `loadTouchedPairs` returns `(member_id, policy_year_id,
  spend_cents, ded_cents, already_fired_csv)` for every touched pair in one
  query; the Java loop only does the inserts. The `string_agg` of existing
  thresholds is parsed back into a `Set<Integer>` so `AlertEvaluator` keeps
  the pure-logic contract. Expected drop for a 1 000-touch file: 3 000 reads
  → 1 read.
- **`/alerts` and `/claim-files` are paginated.** Both default to `size=25`,
  cap at 100, and sort newest first (`fired_at DESC, id DESC` for alerts;
  `uploaded_at DESC, id DESC` for files). Response shape is the same
  `{content, page, size, totalElements, totalPages}` as `MembersPage` so the
  UI has one pagination pattern. `ClaimFileRepository.findByGroupId(Pageable)`
  uses Spring Data's standard pagination against JPA; the alert list is still
  JdbcTemplate for the hand-written `string_agg`-free join.
- **`alert.acknowledged_by_email` is denormalized onto the row** (V3
  migration), backfilled from `app_user.email` for existing rows. The list
  query dropped its `LEFT JOIN app_user u`; the `UPDATE` in acknowledge
  writes both `acknowledged_by_user_id` **and** `acknowledged_by_email` so
  attribution survives a later user delete (which would set the id to NULL
  via the existing FK `ON DELETE SET NULL`). The email is a snapshot at
  acknowledge time, so a later email change on the user row does not retro-
  rewrite history — that is the point of denormalising it.
- **Transaction boundaries are now explicit.** `@Transactional(rollbackFor
  = Exception.class, timeout = 120)` on `ClaimFileIngestService.ingest`,
  `timeout = 60` on `AlertService.fireForFile`, `timeout = 10` on
  `AlertService.acknowledge`. Spring's default only rolls back on
  `RuntimeException`; the explicit `rollbackFor` makes sure a checked
  exception (e.g. a `SQLException` surfacing through a repo wrapper) also
  rolls back. Timeouts keep a runaway ingest from holding locks forever —
  past the timeout, Postgres aborts the tx, nothing persists, and the
  re-upload path (hash dedup) replays safely.

Follow-up — still open, to pick up in Phase 5 or Phase 7:

- **Alert-firing inserts are still a per-threshold loop.** At most 3× the
  touched-pair count — still linear and bounded at the pair count's scale.
  Switching to `batchUpdate` only pays off above ~10 000 touched pairs per
  file (never seen in the brief's data).
- **No load-generator in-tree.** The scale fixes are reasoned from EXPLAIN
  intuition; a synthetic 50 000-row group + an EXPLAIN ANALYZE assertion is
  the right Phase 5 test.
- **DECISIONS.md will need a Phase 5 subsection** covering the version-rule
  matrix, drop-then-rise alert rule, and broader access-control tests when
  those land.

### Testing matrix (Phase 5)

A dedicated test class per grading matrix, each landing in its own small
sub-phase so the branch stays green between drops. Shared plumbing lives in
`backend/src/test/java/.../support/`:
- `JwtTestSupport` mints real JWTs through the running `JwtService` for a
  seeded user, so controller tests exercise the live `JwtAuthenticationFilter`
  path rather than Spring Security Test's `@WithMockUser`.
- `ClaimDbCleanup.wipeClaimTables` owns the five-table delete the ingest tx
  writes to, so adding a table to the ingest path means updating one place.
- `CsvFixture.tpaOne` / `tpaTwo` build in-memory CSV bytes that match the
  parsers' expected shape exactly, so each rule reads next to its assertion
  instead of hiding behind another on-disk fixture file.

The on-disk fixtures under `src/test/resources/fixtures/claims/` stay reserved
for the full-file happy-path smoke tests (Phase 3's and Phase 4's alert
smoke); rule matrices use the in-memory builder.

- **Versioning rule matrix** (`ingest/VersionRuleMatrixTest`) — five cases
  covering the five CLAUDE.md branches: newer-wins, older-ignored,
  same-version-same-values no-op, same-version-different-values error,
  reversed → $0. Each test builds a tiny two-row-max fixture and asserts
  against `claim_version` / `claim_row_error` directly rather than going
  through `SpendService`, so a rule change can't be masked by a spend-query
  change.
- **Alert rule matrix** (`alert/AlertRuleMatrixTest`) — four cases:
  fire-once-per-threshold (two files past 50%, one alert row);
  multiple-thresholds-one-file (the moved `GA_alert_smoke.csv` path);
  drop-then-rise (reversal brings spend to $0, new claim pushes it back
  past 50%, no re-fire); laser override (A-0007's $120k laser wins over
  GA's $50k group deductible — a $60k claim fires 50% once, not 50/75/100).
  The drop-then-rise test is the one most likely to regress on a future
  spend-query edit; it asserts both `firedAlerts` empty on the rise AND
  the total alert count for the member staying at 1.
- **Access-control tenancy matrix** (`security/AccessControlMatrixTest`) —
  sixteen MockMvc cases run through the real filter chain with real JWTs
  minted by `JwtTestSupport`, so the test exercises
  `JwtAuthenticationFilter` + `GroupAccess.assertCanRead` + `@PreAuthorize`
  together rather than any one in isolation. Picked MockMvc + real JWT over
  Spring Security Test's `@WithMockUser` because a real token proves the
  filter + principal-loading path actually wire up; a mocked `SecurityContext`
  bypasses both and would hide a JWT-parsing regression. Shape: broker A on
  group B returns 403 on every tenant-scoped endpoint (claim-files list,
  policy-years, spend, alerts, members, claim-file errors, upload,
  acknowledge); broker A on own group A returns 200 on every GET (one assert
  per endpoint — content is covered elsewhere); broker A on own group A
  returns 403 on the two analyst-only writes; analyst with group A in the
  URL but group B's `policyYearId` returns 404 (the deliberate
  membership-hiding blur in `SpendService`).

Gotcha caught during writing: the content-hash short-circuit fires before
the row-hash no-op can, so a same-values test must differ the file bytes
somehow (a decoy row works). The `sameVersionSameValuesIsNoOp` test carries
a one-line comment to that effect.

### CI (Phase 5)

One workflow at `.github/workflows/ci.yml`, two jobs — backend and frontend
run in parallel on `ubuntu-latest`.

- **Backend job** runs `mvn -B -ntp verify` against a GH service container
  of `postgres:16-alpine`. The job runs directly on the runner, so the
  service is reachable at `localhost:5432`; `DATABASE_URL` is set in the
  step env to the right JDBC URL (port 5432, not the 55432 the host
  mapping uses locally to dodge a Windows native Postgres). `JWT_SECRET`
  is set to a CI-only value long enough for jjwt's HS256 (the production
  one belongs in a secret manager, per `PRODUCTION.md`). `SEED_ON_STARTUP`
  stays `"true"` so the seed loader populates GA/GB/GC/GD, lasers, and the
  three test users every CI run. `cache: maven` on `setup-java@v4`
  handles `~/.m2`.
- **Frontend job** runs `npm ci` + `npm run build`. The project's `build`
  script is `tsc -b && vite build`, so a TypeScript error fails CI — no
  separate typecheck step needed. `cache: npm` + `cache-dependency-path:
  frontend/package-lock.json` on `setup-node@v4` handles `~/.npm`.

Why GH service container, not Testcontainers in CI? The local shortcut
list has the "Testcontainers vs Docker-Desktop pipe on Windows" row;
flipping that back on would help local dev but not CI (which runs on
Linux where the pipe problem doesn't exist). A GH service container is
simpler — one `services:` block, no Testcontainers lifecycle to think
about, and tests connect via env-var URL exactly the way they do with
compose Postgres locally. That shortcut row stays open for the Windows
local-dev path.

Triggers: `push` on every branch plus `pull_request`. That gives us
green-check feedback on feature branches before a PR opens, and the
required green on the PR itself.

A third job, `terraform`, was added in Phase 6: `fmt -check`,
`init -backend=false` and `validate` on `infra/`. It needs no cloud
credentials and never plans or applies anything.

### Infrastructure (Phase 6)

Terraform for one cloud target lives in `infra/`. It is validated in CI but
never applied (CLAUDE.md: infrastructure must *read* correctly, not *run*).

- **GCP, not AWS.** Earlier docs said AWS (ECS Fargate + RDS + ALB). We moved
  to GCP for two reasons. The team knows GCP and will have to explain this
  design, and infrastructure you can defend beats infrastructure that
  matches an earlier note. Cloud Run is also the smallest correct footprint
  for one container API plus one static frontend: HTTPS is built in, there's
  no load balancer, task definition or NAT to configure, and the Terraform
  comes to about 280 lines of code against an estimated 500+ for the AWS equivalent. All
  three clouds sign a HIPAA BAA, so the choice doesn't change the
  health-data story.
- **Flat root module, one file per concern** (`network.tf`, `database.tf`,
  `run.tf`…). Sub-modules would add indirection without adding reuse at this
  size; a flat folder is also easier to read top to bottom.
- **Database has a private IP only.** Cloud SQL Postgres 16 with
  `ipv4_enabled = false` and `ssl_mode = ENCRYPTED_ONLY`, reached by Cloud Run
  through direct VPC egress. There is no internet path to health data, even
  with a leaked password. It runs as a regional instance (standby in a second
  zone) with backups, point-in-time recovery and deletion protection.
- **Secrets never sit in the service definition.** The DB password and
  `JWT_SECRET` are generated by Terraform, stored in Secret Manager, and
  referenced by Cloud Run at start-up.
- **One service account per service.** The backend's can read exactly its two
  secrets. The frontend's has no roles at all. Neither uses the default
  compute service account, which has Editor rights on the whole project. No
  `roles/cloudsql.client` either: that role is for the Cloud SQL connector,
  and the backend connects straight to the private IP.
- **No application changes between compose and Cloud Run.** The backend reads
  `DATABASE_URL`, `JWT_SECRET` and friends from env vars (`application.yml`).
  The frontend's nginx proxy target is now an env var too (`BACKEND_URL`,
  filled into `nginx.conf.template` at container start), set to
  `http://backend:8080` in compose and to the backend's Cloud Run URL in
  Terraform. The proxy forwards the backend's host name, which Cloud Run
  needs to route the request.
- **`SEED_ON_STARTUP=false` on Cloud Run.** The seed users share the password
  `password`, which is fine for local and CI runs and wrong for anything
  holding health data. A demo deployment would turn it on deliberately.
- **Flyway runs on container start**, same as locally. A Cloud Run startup
  check on `/actuator/health` (up to ~2 minutes) keeps a revision from taking
  traffic until migrations have finished.
- **Both services are public.** The API already requires a JWT on every route
  except login and health. Making the backend private would need the
  frontend to send identity tokens, for no gain at this stage.

### Brief dataset check (Phase 7)

- **All 16 brief claim files are test fixtures, byte-for-byte.** `BriefDatasetTest`
  loads them in file-name order (the order the brief says they arrive) and
  pins every file's counts plus exactly four bad rows: unknown member
  (`GA_2026-02` row 45), member from another group (`GA_2026-03` row 140),
  unreadable amount (`GA_2026-05` row 18), and same version with different
  values (`GA_2026-08` row 7, claim 101410; the first value is kept).
  Ignored rows are TRAILER summaries, one older version arriving late
  (`GA_2026-06`) and one row repeated in the same file (`GA_2026-07`).
- **`.gitattributes` keeps `*.csv` byte-for-byte**, as the brief's own repo
  does. TPA files are outside input, line endings included, and the
  duplicate-upload check hashes raw bytes, so tests must see the real bytes.
- **Error reasons name the column and value** ("Unreadable Paid Amount
  'N/A'") instead of passing on a Java exception message, and a member who
  exists in another group is reported as such. A row too short to have the
  column reports "Missing <column>" rather than failing the file.
- **Spend is ranked by % of deductible, not dollars.** The analyst persona
  wants members "ranked by how close they are to their deductible"; with
  lasers, dollars and closeness disagree (A-0007's $60k against a $120k
  laser is 50%, below a $40k member at 80%).

### Hardening (Phase 8)

A fresh-clone run and a code review after Phase 7. Each fix has a test that
fails without it.

- **Acknowledge reads the alert back by id.** It used to search the group's
  100 newest alerts, so acknowledging any older alert answered 404 and rolled
  back (`AcknowledgeOldAlertTest`).
- **Row-error reasons are cut to the 500-character column**, so one garbled
  cell is reported instead of failing the whole upload with a 500.
- **A UTF-8 byte-order mark is stripped** before the layout check. Excel's
  "CSV UTF-8" adds one, and the file was rejected as an unknown layout.
- **Client mistakes get 4xx, not 500.** The error handler extends Spring's
  `ResponseEntityExceptionHandler`, so malformed JSON, mistyped or missing
  parameters, unknown paths and wrong methods map to 400/404/405 instead of
  the catch-all 500 (`ClientErrorStatusTest`).
- **Actuator exposes `health` only.** Brokers from outside firms could read
  `/actuator/metrics` and `/actuator/info`.
- **No public JWT key outside the demo.** `JwtService` refuses to start with
  the fallback key from `application.yml` when seeding is off
  (`JwtSecretGuardTest`).
- **Dependencies:** Spring Boot 3.3.5 → 3.5.16 and `react-router-dom` 6 → 7.
  OSV.dev listed ~100 advisories against the backend's runtime libraries on
  3.3.5 and 33 on 3.5.16. Neither upgrade needed code changes.

### Brief verification fixes (Phase 9)

A review against the brief, running the stack and loading hand-made files the
brief didn't ship. Each fix has a test that fails without it.

- **Unknown claim status is a bad row, not a payment.** TPA One accepted any
  status other than `REVERSED` as paid, and TPA Two any other than `V`. A
  `VOID` row for $60,000 loaded at full value and fired false 50/75/100%
  alerts. Only `PAID`/`REVERSED` and `P`/`V` are accepted now, case-insensitive;
  anything else is reported as "Unreadable Status '…'". Guessing would put a
  wrong number in front of the analyst; rejecting puts the row in front of
  them instead.
- **Impossible dates are reported.** `M/d/yyyy` with Java's default SMART
  resolver turned `02/30/2026` into 28 February. TPA One now parses with
  `M/d/uuuu` and `ResolverStyle.STRICT`. TPA Two's ISO dates were already strict.
- **One ingest per group at a time.** `pg_advisory_xact_lock(group_id)` at
  the start of the ingest transaction, released at commit. Without it two
  concurrent files each summed spend without the other's uncommitted rows, so
  a threshold they crossed together never fired (`AlertRuleMatrixTest`
  reproduces it: 0 alerts without the lock, 1 with it). It also makes two
  identical concurrent uploads resolve as a duplicate instead of a
  unique-key 500. Different groups still load in parallel.
- **Analyst alert queue across all groups.** `GET /api/alerts` (analyst only,
  checked by `@PreAuthorize` and again in the service) lists every group's
  alerts, newest first, sharing one query with the per-group list. The
  Alerts page opens on it for analysts; brokers still pick one of their groups.
- **Logout clears the query cache**, so the next user on the same tab never
  sees the previous user's groups or alerts, even for a moment. The 401 path
  already reloads the page, which empties the cache.
- **CI builds the Docker images** (`docker compose build`), since item 7 of
  the brief depends on them.
- **TPA Two row numbers are file line numbers.** The record number skipped
  the `#` comment line, so every reported row was one short. It now uses the
  parser's line number, as `ParsedRow` documents.
- **A token for a deleted user gets 401**, not a 500 from an uncaught
  `UsernameNotFoundException` in the JWT filter.
- **Negative `PAID` amounts load as negative spend.** Kept on purpose: TPAs
  send adjustments as negative lines, and the version rules already make the
  newest version the whole value of a claim. Revisit if a TPA's negatives turn
  out to be reversals with a separate status.

## Shortcut list

| Shortcut | Why acceptable now | What could go wrong | Signal to fix | Rough fix cost |
|---|---|---|---|---|
| Reference seed only runs on **empty** DB | Avoids accidental overwrite in local dev | If schema drifts between phases, seed stays stale; new reference rows won't appear | After a migration adds columns, rerunning seed is a no-op | 1h (per-table upsert that handles new columns) |
| Seed password is `"password"` | Convenience for grader + local dev | Shared across all seed users | Any shared or hosted environment | 15m (env-sourced per-user passwords) |
| PWA icons are SVG only | Modern browsers accept SVG manifest icons | Some installers (older Safari, some Android launchers) want PNG | Any install surface that refuses to install | 30m (generate PNG set with `@vite-pwa/assets-generator`) |
| `SeedLoader` runs in integration tests too | Keeps the smoke test close to a real boot | Adds a few hundred ms to each test start; couples tests to seed state | Test suite slows noticeably, or a test needs an empty DB | 15m (profile-gated `SEED_ON_STARTUP=false` in tests) |
| Backend tests use the compose Postgres on local Windows, not Testcontainers | Windows + Docker Desktop 4.54 pipe returns a stub to raw HTTP clients (the Testcontainers Java client). CI side-stepped by using a GH Postgres service container on Linux (see "CI (Phase 5)" above), so this shortcut only binds on local Windows now | Test state can carry between runs on local Windows (CI is a fresh service container every run); CLAUDE.md's "Testcontainers only" is violated for the local path | A dev who wants in-process Testcontainers locally, or we move CI to a matrix that includes Windows | 10m (restore `@Testcontainers + @ServiceConnection`; already imported in pom) |
| JPA entities only for the rows an endpoint lists; writes stay `JdbcTemplate` | Hot-path inserts (claim_version, claim_row_error) are faster and more predictable without JPA dirty-check; entities add value when a row is returned to the UI | Two SQL "styles" in the repo | A future query needs type-safe joins across claim/claim_version | 1–2h to flesh out entities + repos for `Claim`, `ClaimVersion`, `Member`, `PolicyYear` |
| Ingest parses the whole file into memory and does per-row DB round-trips (~3 queries/row) | Brief's monthly files are ~300 rows / ~20 KB; a 300-row file ingests in under a second | Pathological files (50 k rows, >10 MB) would hold the whole upload in a byte array AND cost ~150 k queries | Any single file routinely >50 k rows or >10 MB, or an "optional extras" benchmark at 200 k rows | 2–3h: stream the `CSVParser`, batch inserts via `JdbcTemplate.batchUpdate`, drop the per-row max-version lookup in favour of a per-file in-memory map keyed by `(claim_id)` |
| "Summary row" treated as ignored, not errored | TRAILER is routine per-file metadata; reporting it as an error every month would train the user to ignore the error column | Grader may read the brief as "every unusable row must be reported" | Grader feedback | 10m: flip the branch to count-as-error and update the one count |
| Spend recomputed from `claim_version` on every `/spend` and alert-fire call (no materialised table) | Data volume is modest (hundreds of versions per group-year); the `WITH latest` CTE runs in milliseconds and avoids an invalidation bug surface | At production volumes, a hot dashboard could fan out to many of these per minute | Spend view latency starts showing in logs, or an "optional extras" benchmark | 2h: a materialised view refreshed at the end of each ingest tx, with a trigger in Phase 7 doing the same for out-of-band writes |
| `Alert` has a JPA entity but writes go through `JdbcTemplate` | Same split as Phase 3 — entity exists because it's a mild convenience, but the hot path (fire) uses `ON CONFLICT DO NOTHING RETURNING id` which JPA cannot express cleanly | Two styles for alert writes | A future endpoint needs typed updates (bulk-ack, bulk re-open) | 30m: switch acknowledge to JPA `save` after `find` |
| Alert-firing inserts loop per threshold (post-scale fix 2) | Read side now 1 aggregate SQL for the whole file; inserts remain a loop bounded at 3× touched-pair count | At 10 k+ touched pairs per file, the per-threshold round-trip cost adds up | A benchmark file at 50 k rows or a profile in Phase 7 | 30m: `batchUpdate` on the INSERT, then follow-up SELECT for the generated ids |
| No in-tree synthetic load generator for the scale fixes | Fixes were reasoned from EXPLAIN intuition on a 300-row DB; the brief does not require a load test | A planner regression could pass tests and still hit a slow plan at real volume | A performance test lands in Phase 5 or 7 | 1–2h: generate a 50 k-row member + claim_version fixture, add an EXPLAIN assertion test |
| Generated DB password and JWT secret are stored in Terraform state | Terraform creates them, so it records them; one fewer manual step | Anyone who can read the state bucket can read the secrets | First real `terraform apply` | The state bucket is private, versioned, CMEK-encrypted and limited to the deploy identity; or create the secret versions outside Terraform and reference them by name |
| Frontend is nginx on Cloud Run, not a CDN | Same image as compose; one less moving part | Every static asset is served by a container; no edge caching | Real traffic, or slow first loads far from the region | 1–2h: Cloud Storage bucket + Cloud CDN behind a load balancer |
| No custom domain, Cloud Armor (WAF) or deploy pipeline | Brief asks for IaC that reads correctly, not a running deployment; CI validates the Terraform but never applies it | `*.run.app` URLs only; no rate limit on `/api/auth/login`; images built and pushed by hand | Any deployment beyond a demo | 2–4h: GitHub → GCP via Workload Identity Federation, a load balancer with Cloud Armor and a managed certificate |
| 33 known advisories remain in backend libraries on Spring Boot 3.5.16; Vite's dev server has a critical one | 3.5.16 is the newest 3.x and needed no code changes. Clearing the rest takes Spring Boot 4 (Jackson 3 and other breaking changes), too large a migration this close to submission. Vite's issue is in the local dev server only; production serves the built files from nginx | Some advisories may be reachable (Tomcat and Jackson ones especially); none was triaged one by one | Any real deployment, or a new advisory rated high for Tomcat or Spring MVC | 1–2 days: Spring Boot 4 + Vite major upgrade, then re-run the suite and OSV check |
