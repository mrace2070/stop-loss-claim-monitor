# CLAUDE.md — AI collaborator guide

This file is loaded by Claude Code (and is useful for Cursor / Copilot) to keep AI output on-script for this repo.
Read it before editing code. If a request conflicts with something here, surface the conflict before changing code.

## What this repo is

A take-home engineering assessment: a small full-stack app for a fictional health insurer that sells **specific
stop-loss cover** to self-funded employers. Analysts upload monthly claim files from third-party administrators
(TPAs). The app keeps a running total of each member's spend per policy year and raises alerts as members approach
their deductible. All data is synthetic.

Submission requirements (grading signals):

1. Login with two roles: **analyst** and **broker**. API enforces tenancy (broker only sees own groups).
2. Claim-file upload for **two different TPA layouts**. Bad rows reported with file + row + reason. Re-uploading the
   same file must not change any totals.
3. Spend per member per policy year, with deductible, % used, excess.
4. Alerts at 50/75/100%, analyst view of open alerts, acknowledge-with-note.
5. Relational DB with migrations.
6. Tests for claim-version rules, alert rules, and at least one access-control test.
7. `docker compose up` (or one command) runs everything with seed data + logins.
8. CI (GitHub Actions) that would build and run tests.
9. Infrastructure as code (Terraform) for one cloud target.

Required docs at repo root: `README.md`, `DECISIONS.md`, `AI.md`, `PRODUCTION.md`.

## Business rules — treat as contract

### Reference data (seeded at startup from `src/main/resources/seed/`)

- `policies.csv` — each group has one or more **policy years** with a **specific deductible**. The deductible can
  change between years. Columns: `group_id, group_name, policy_start, policy_end, specific_deductible`.
- `lasers.csv` — specific members with their own **higher deductible** for one policy year (a "laser"). A laser
  **replaces** the group's deductible for that member in that year.
  Columns: `group_id, member_id, policy_start, specific_deductible`.
- `members.csv` — every member → the group they belong to. Columns:
  `group_id, member_id, first_name, last_name, date_of_birth, relationship`.

Some groups listed in reference data will not have claim files yet. That is expected.

### Claim files (uploaded through the app)

Each file holds one group's claims. Filename starts with the group ID (`GA_…` = Group A, `GB_…` = Group B).
Each TPA uses its **own CSV layout**. Current data has two TPAs; the grader will also load files we have not seen,
so parsers must be robust and the pipeline must fail gracefully on unknown layouts.

### Claim versions — **the trickiest invariant**

1. A claim is identified by **(group_id, claim_id)**, where `claim_id` is scoped to the group.
2. Every row is **one version** of a claim. Higher `version` number = newer.
3. **Newest version replaces all earlier ones.** NEVER sum versions.
4. A reversed / voided version means that claim now pays **$0**, whatever amount the row shows.
5. A version older than one already loaded → ignore.
6. The **same version** loaded again with the **same values** → no-op. With **different** values → report as an error.
7. Bad rows (unknown member, member from another group, unparsable amount/date, summary rows) are reported with
   file + row number + reason and skipped.

### Spend

- A claim counts toward the policy year that contains its **service date** (when care happened), **not** the paid date.
- A claim whose service date falls in none of the group's policy years does not count at all.
- Member's spend for a policy year = total of the **current versions** of their claims in that year.
- Excess = `max(0, spend − deductible)` where `deductible` = laser if one exists for (member, policy year), else the
  group's year deductible.

### Alerts

- Thresholds: **50%, 75%, 100%** of the applicable deductible for that (member, policy year).
- Fire alerts after each file upload. A single file may cross several thresholds; fire one alert per crossed threshold.
- Each threshold fires **at most once** per (member, policy year). If spend later drops (reversal) and rises again,
  do **not** re-fire.
- Lifecycle: `open` → `acknowledged` (analyst, with a note).

### Idempotency

- Re-uploading the same file (same content hash) → no state change.
- Re-uploading a corrected file (same filename, different content) → process normally; only differing version rows
  change state.
- The ingest of one file is **atomic**: either the whole file lands or none of it does.

## Stack

| Layer | Choice |
|---|---|
| Backend language | Java 21 (LTS) |
| Framework | Spring Boot 3.5.x |
| Build | Maven |
| DB | PostgreSQL 16 |
| Migrations | Flyway |
| Security | Spring Security + JWT (jjwt) |
| CSV | Apache Commons CSV |
| Mapping | MapStruct |
| Boilerplate | Lombok |
| Tests | JUnit 5, Mockito, Spring Boot Test, MockMvc, Testcontainers (Postgres) |
| Frontend | React + TypeScript + Vite + Tailwind, delivered as a PWA |
| Frontend data | TanStack Query + Axios |
| Container | Docker, docker-compose |
| CI | GitHub Actions |
| IaC | Terraform targeting GCP (Cloud Run + Cloud SQL Postgres + Secret Manager), under `infra/` |

Java base package: **`com.stoploss.monitor`**.

## Code conventions

### Java / Spring

- Java 21 features welcome: records, pattern matching, sealed classes, `var` where it improves clarity.
- Layering: `controller → service → repository`. Controllers do mapping + validation only; services hold business logic;
  repositories are thin JPA interfaces. Keep pure business logic (spend calculator, version resolver, alert threshold
  evaluator) as plain classes with no Spring annotations so they are trivially unit-testable.
- Money as `long` cents (`BIGINT` in Postgres). **Never floating point for currency.**
- Dates as `java.time.LocalDate` for service / policy dates; `java.time.Instant` for timestamps.
- DTOs are records. Entities are classes with Lombok (`@Getter`, `@Setter` sparingly — prefer immutable where possible).
- Validation via Bean Validation annotations on DTOs; `@Valid` on controller methods.
- Exceptions: a small hierarchy under `com.stoploss.monitor.common.error` + a `@RestControllerAdvice` that maps to
  RFC 7807 problem JSON.
- Transactions: `@Transactional` at the service layer, not controller or repository. Ingest of one file = one tx.
- Prefer constructor injection; no field injection.
- No `@Autowired` where constructor injection suffices.
- Log format: SLF4J + structured key-value fields where it matters. No `System.out`.

### Database

- `snake_case` for columns and tables; singular table names (`claim`, `claim_version`, not `claims`).
- One Flyway migration per logical change. Never edit an applied migration — add a new one.
- All FKs are `ON DELETE RESTRICT` by default. Audit before relaxing.
- Money columns: `BIGINT NOT NULL` (cents).
- Indexes on every FK, plus the ones a query planner would ask for: `(group_id, claim_id_external)`,
  `(member_id, policy_year_id, threshold)`, etc.

### Testing

- **Unit** tests: pure JUnit, no Spring context. Fast. Cover the version resolver, spend calculator, and parsers.
- **Integration** tests: `@SpringBootTest` with a real Postgres: the compose one locally, a service container in CI
  (Testcontainers is parked; see the shortcut list in `DECISIONS.md`). No H2. No mocked DB. Reason: version/alert idempotency is only meaningful against the real engine's constraint behaviour.
- Fixtures: put the real CSVs from the brief under `src/test/resources/fixtures/claims/` and parse them in tests.
- Required test coverage (grading):
  - Versioning: newer wins · older ignored · same-version same-values no-op · same-version different-values error ·
    reversed/voided version → $0.
  - Alerts: fire once per threshold · multiple thresholds crossed in one file each fire · spend-drop-then-rise does
    not re-fire.
  - Access control: broker A requesting Group B data → 403, enforced at the API layer.

### React / frontend

- Vite + React + TS, Tailwind, `vite-plugin-pwa` for the service worker + manifest.
- Data fetching through TanStack Query; no raw `useEffect` for server state.
- Keep UI functional, not fancy. Backend is the graded surface.

## What the AI should hold back on

These are the parts the grader will probe. The human is driving them; AI may propose but the human must review
line-by-line before committing. Flag before editing:

- The claim-version resolver (ordering, same-version diff detection).
- The alert state machine (at-most-once per threshold).
- The ingest transaction boundary and idempotency check (file content hash + per-version row hash).
- Access-control enforcement in the service layer.
- Any Flyway migration that touches an existing table once seeded.

## What the AI is encouraged to do freely

- Scaffold boilerplate: entities, repositories, controller plumbing.
- Write unit tests from the versioning / alert invariants above.
- Generate Dockerfile, docker-compose.yml, GitHub Actions workflow, Terraform skeleton.
- Draft docs (README, PRODUCTION) from committed code.
- Write CSV parsers given a sample file; the human reviews against the rules.

## How to leave a note for next time

If AI makes a judgment call that deviates from a rule here, **also** add one line to `DECISIONS.md` explaining why
so the shortcut list stays honest. Similarly: when AI gets something wrong and we catch it, log a one-liner in
`AI.md` under "Where AI got it wrong" — we need at least three concrete examples at submission.

## Non-goals

- Fancy UI / design polish.
- Real email delivery for alerts (an outbox table is enough if we pick the extra).
- Multi-region / HA for the take-home; discussed in `PRODUCTION.md`.
- Running CI or `terraform apply`; infra must *read* correctly, not *run*.
