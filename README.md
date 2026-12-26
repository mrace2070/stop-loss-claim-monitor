# Stop-Loss Claim Monitor

A small full-stack app for a fictional health insurer that sells stop-loss
cover to self-funded employers. Analysts upload monthly claim files from two
claims administrators (TPAs), each in its own CSV layout. The app keeps each
member's spend per policy year and raises alerts at 50%, 75% and 100% of
their deductible.

> Take-home engineering assessment. All data is synthetic.

## Run it

Needs Docker. From the repo root:

```bash
docker compose up --build
```

| Service | URL | Notes |
|---|---|---|
| Frontend | <http://localhost:5173> | React PWA served by nginx; proxies `/api` to the backend |
| Backend | <http://localhost:8080> | Spring Boot API; health at `/actuator/health` |
| Postgres | `localhost:55432` | Host port 55432, not 5432, to avoid clashing with a local Postgres |

The first start creates the schema (Flyway) and loads the reference data:
groups, policy years, members, lasers and three users.

## Log in

All three seeded users have the password `password` (local and CI only;
the Cloud Run deployment never seeds them).

| Email | Role | Can see |
|---|---|---|
| `analyst@example.test` | Analyst | All groups; can upload files and acknowledge alerts |
| `broker.a@example.test` | Broker | Group A only, read-only |
| `broker.b@example.test` | Broker | Group B only, read-only |

## Try it

The brief's sample files are in `backend/src/test/resources/fixtures/claims/`.

1. Log in as the analyst. On **Upload**, pick Group A and upload
   `GA_2026-01.csv`: 222 rows, 221 loaded, 1 ignored (the file's TRAILER
   summary row), no alerts.
2. Upload `GA_2026-04.csv`: 226 rows loaded and two alerts fire, both for
   member A-0011 (50% and 75% of the $50,000 deductible).
3. Upload `GA_2026-04_resend.csv`. It's byte-for-byte the same as the
   previous file, so it's reported as a duplicate and nothing changes.
4. Pick Group B and upload `GB_2026-04.csv` (the second TPA's layout): 181
   rows loaded.
5. **Spend** shows each member's spend, deductible, % used and excess for a
   policy year, closest to their deductible first. **Alerts** opens on every
   group's open alerts, newest first; **Acknowledge** needs a note.
6. To see bad-row reporting, upload `GA_2026-03.csv` and `GA_2026-05.csv`
   (both contain rows the brief planted). **Files** shows each rejected row
   with its row number and reason: "Member B-0004 belongs to group GB, not
   GA" and "Unreadable Paid Amount 'N/A'".
7. Log in as `broker.a@example.test`. Only Group A is listed, and the
   **Upload** page and **Acknowledge** button are not shown. The API refuses
   Group B directly:

   ```bash
   TOKEN=$(curl -s -X POST http://localhost:5173/api/auth/login \
     -H 'Content-Type: application/json' \
     -d '{"email":"broker.a@example.test","password":"password"}' \
     | sed -E 's/.*"token":"([^"]+)".*/\1/')
   # Group B is id 2 on a fresh database
   curl -s -o /dev/null -w '%{http_code}\n' \
     -H "Authorization: Bearer $TOKEN" http://localhost:5173/api/groups/2/alerts
   # 403
   ```

## Architecture

Full diagrams (runtime, upload pipeline, data model, local and GCP deployment): open [`docs/architecture.html`](docs/architecture.html) in any browser. It is self-contained and works offline. The sketch below is the short version.

```
 Browser (React PWA)
    │  HTTPS, JWT in Authorization header
    ▼
 nginx ── serves the built frontend; proxies /api/* to the backend
    │
    ▼
 Spring Boot API
    ├─ JwtAuthenticationFilter ─ reloads the user and their groups on every request
    ├─ controllers ─ validation and mapping only
    ├─ services ─ GroupAccess.assertCanRead(...) first, then business logic
    │     upload: parse (TPA One / TPA Two, chosen by header)
    │             → per row: member check, version rules, policy year by service date
    │             → alerts for thresholds crossed            ── one transaction per file
    │     spend:  latest version per claim, summed per member and policy year
    └─ JdbcTemplate / JPA
    │
    ▼
 PostgreSQL 16 ── schema by Flyway; reference data seeded at start-up
```

- Business rules sit in plain classes with no Spring (`SpendCalculator`,
  `AlertEvaluator`), so the matrices test them directly.
- Tenancy is checked in the service layer, not the UI, so a broker calling
  the API directly gets the same 403.
- Locally it's three compose containers. In `infra/` it's the same two
  images on Cloud Run with Cloud SQL behind a private IP.

## What's covered

| Brief requirement | Where |
|---|---|
| 1. Analyst and broker roles; brokers see only their groups | `backend/.../security/` (JWT filter, `GroupAccess`), `SecurityConfig` |
| 2. Upload for two TPA layouts; bad rows reported; re-upload changes nothing | `backend/.../ingest/` (`TpaOneParser`, `TpaTwoParser`, `ClaimFileIngestService`) |
| 3. Spend per member per policy year: deductible (laser override), % used, excess | `backend/.../spend/` |
| 4. Alerts at 50/75/100%, analyst acknowledge with a note | `backend/.../alert/` |
| 5. Relational database with migrations | PostgreSQL 16, Flyway `V1`–`V3` in `backend/src/main/resources/db/migration/` |
| 6. Tests for claim versions, alerts and access control | See "Tests" below |
| 7. One command runs everything with seed data and logins | `docker compose up --build` |
| 8. CI | `.github/workflows/ci.yml` |
| 9. Infrastructure as code | `infra/` (Terraform, GCP) |

## Tests

The backend tests run against the compose Postgres, so start it first.
Needs Java 21 and Maven.

```bash
docker compose up -d postgres
cd backend
mvn test
```

67 tests, including the three rule matrices the brief asks for:

| Class | What it proves |
|---|---|
| `ingest/BriefDatasetTest` | All 16 brief claim files, byte-for-byte and in file-name order: exact counts per file and exactly the four planted bad rows (unknown member, member from another group, unreadable amount, same version with different values) |
| `ingest/VersionRuleMatrixTest` | Newer version wins; older ignored; same version + same values is a no-op; same version + different values is an error; a reversed version counts as $0 |
| `alert/AlertRuleMatrixTest` | Each threshold fires once; one file can cross several; a drop then rise does not re-fire; a laser deductible overrides the group's; two uploads at once still fire the threshold they cross together |
| `security/AccessControlMatrixTest` | Broker A gets 403 on every Group B endpoint and on analyst-only actions; 200 on its own group; a policy year from another group returns 404; only analysts get the all-groups alert list; a token for a deleted user gets 401 |
| `ingest/IngestRobustnessTest`, `common/ClientErrorStatusTest` | A file with an Excel byte-order mark loads; a huge bad value is reported, not a 500; client mistakes get 400/404/405; brokers can't read actuator metrics |

## CI

`.github/workflows/ci.yml` runs on every push and pull request, with four
parallel jobs:

- **backend:** `mvn verify` against a Postgres 16 service container.
- **frontend:** `npm ci` and `npm run build` (TypeScript type-check + Vite build).
- **terraform:** `fmt -check`, `init -backend=false` and `validate` on `infra/`. No cloud credentials.
- **images:** `docker compose build`, so a broken Dockerfile or nginx template fails CI.

## Infrastructure

`infra/` is Terraform for Google Cloud: two Cloud Run services (API and
frontend), Cloud SQL Postgres 16 with a private IP only, Secret Manager for
the database password and JWT secret, Artifact Registry, and one service
account per service. It's validated in CI and has never been applied.
Design notes are in [`DECISIONS.md`](DECISIONS.md) ("Infrastructure
(Phase 6)").

To deploy for real, build and push both images to the Artifact Registry
repository, then:

```bash
cd infra
terraform init -backend-config="bucket=<state-bucket>" -backend-config="prefix=stoploss"
terraform apply -var project_id=<project> \
  -var backend_image=<region>-docker.pkg.dev/<project>/stoploss/backend:<tag> \
  -var frontend_image=<region>-docker.pkg.dev/<project>/stoploss/frontend:<tag>
```

On a brand-new project, apply `google_artifact_registry_repository.images`
first (`-target`), so the repository exists before you push the images.

## Stack

- **Backend:** Java 21, Spring Boot 3.5, Spring Security (JWT), JPA + JdbcTemplate, Flyway, PostgreSQL 16
- **Frontend:** React 18, TypeScript, Vite, Tailwind, TanStack Query; installable PWA
- **Ops:** Docker Compose, GitHub Actions, Terraform (GCP)

## Documents

- [`DECISIONS.md`](DECISIONS.md): design decisions and the shortcut list (what was cut, the risk, and when to fix it)
- [`AI.md`](AI.md): how AI tools were used, where they went wrong, and what wasn't handed to them
- [`PRODUCTION.md`](PRODUCTION.md): what changes for 50 insurers, 5M members and ~100M claim rows a year
- [`PHASE5_BREAKDOWN.md`](PHASE5_BREAKDOWN.md), [`PHASE6_BREAKDOWN.md`](PHASE6_BREAKDOWN.md): how the last two phases were sequenced

## License

Private take-home project; shared under no license. Do not reuse without permission.
