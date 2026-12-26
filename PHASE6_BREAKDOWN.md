# Phase 6 — breakdown and sequence

## Context

Phase 5 closed brief requirements 6 (test matrices) and 8 (CI). Two items are
still open before submission:

- **Brief requirement 9: infrastructure as code (Terraform) for one cloud
  target.** Not started. CLAUDE.md says the infrastructure must *read
  correctly, not run*: nobody runs `terraform apply`, and the grader judges
  the design by reading it.
- **README.md** still says "Scaffolding in progress". A grader landing cold
  needs login details, run and test commands, and the list of features.

**User decision: target GCP, not AWS.** The user has worked with GCP and is
still learning AWS, and will likely be asked to walk through the
infrastructure in an interview. GCP Cloud Run also needs the least
Terraform (~150–250 lines, against ~400–600 for AWS ECS + ALB). The cost is
rewriting the AWS wording already in CLAUDE.md, README.md, DECISIONS.md and
PRODUCTION.md, and logging the switch in DECISIONS.md.

**User decision: add a Terraform job to CI** (`fmt -check` + `validate`, no
cloud login), so the `.tf` files get a green check on every push.

Delivered in five sub-phases, each ending in a usable state. Same pattern
as Phase 5: the sequence is also copied to `PHASE6_BREAKDOWN.md` at the repo
root as the first action of 6A.

## Sequence

```
6A  Frontend nginx reads the backend URL from an env var   (prereq for 6B)
 │
6B  Terraform files under infra/                            (GCP resources)
 │
6C  CI: third job runs terraform fmt + validate
 │
6D  Docs: switch AWS wording to GCP + log the decision
 │
6E  README refresh
```

**Hard order:** 6A → 6B → 6C. 6D and 6E are docs only and can swap.

---

## 6A — Frontend proxy target from an env var

**Why.** `frontend/nginx.conf` hardcodes `proxy_pass http://backend:8080/api/;`,
which only works on the compose network. On Cloud Run the backend has its
own HTTPS URL, so the frontend container needs that URL at startup.

**Change.** Use the official nginx image's built-in template feature: any
file in `/etc/nginx/templates/*.template` is filled in from env vars at
container start. Env vars that aren't set (such as nginx's own `$host`)
are left alone, so the rest of the config is unchanged.
- Rename `frontend/nginx.conf` → `frontend/nginx.conf.template`. Change the
  proxy line to `proxy_pass ${BACKEND_URL}/api/;`.
- Replace `proxy_set_header Host $host;` with `proxy_set_header Host
  $proxy_host;` and add `proxy_ssl_server_name on;`. Cloud Run routes each
  request by its Host header, so the proxied request must carry the
  backend's host name, not the frontend's. `proxy_ssl_server_name` sends that
  host name during the HTTPS handshake. Both are harmless on compose.
- `frontend/Dockerfile`: copy the template to
  `/etc/nginx/templates/default.conf.template` instead of
  `conf.d/default.conf`.
- `docker-compose.yml`: give the frontend service
  `environment: BACKEND_URL: http://backend:8080`.

**Verify.** `docker compose up --build -d`, then log in through
http://localhost:5173 and load the Files page. `/api` calls must still reach
the backend. `docker compose exec frontend cat /etc/nginx/conf.d/default.conf`
shows the filled-in URL.

---

## 6B — Terraform under `infra/` (GCP)

One flat root module, one file per concern. No sub-modules: at this size
they add indirection without adding clarity, and a flat folder is easier
to walk through in an interview.

| File | What it declares |
|---|---|
| `versions.tf` | Terraform ≥ 1.6; pinned `google` and `random` providers; `backend "gcs" {}` for remote state (bucket name given at `init`, so nothing project-specific is hardcoded) |
| `variables.tf` | `project_id`, `region` (default `europe-west2`), `backend_image`, `frontend_image` |
| `apis.tf` | `google_project_service` for run, sqladmin, secretmanager, artifactregistry, servicenetworking, compute |
| `network.tf` | VPC + one subnet for Cloud Run egress; a reserved private IP range and a `google_service_networking_connection` so Cloud SQL gets a **private IP only** |
| `database.tf` | Cloud SQL Postgres 16 (`ipv4_enabled = false`, `ssl_mode = ENCRYPTED_ONLY`, backups + point-in-time recovery, `deletion_protection = true`), database `stoploss`, user `stoploss`, password from `random_password` |
| `secrets.tf` | Secret Manager secrets for the DB password and `JWT_SECRET` (64 random characters), each with one version |
| `registry.tf` | Artifact Registry Docker repo for both images |
| `iam.tf` | One runtime service account. Grants: `roles/cloudsql.client`, and `roles/secretmanager.secretAccessor` on the two secrets only, not the whole project |
| `run.tf` | Two `google_cloud_run_v2_service` resources. **Backend:** env `DATABASE_URL=jdbc:postgresql://<private-ip>:5432/stoploss?sslmode=require`, `DATABASE_USERNAME`, `SEED_ON_STARTUP=false`; `DATABASE_PASSWORD` and `JWT_SECRET` read from Secret Manager; direct VPC egress so it reaches the private DB. **Frontend:** container port 80, env `BACKEND_URL` set to the backend service's URL. Both public (`allUsers` → `roles/run.invoker`); the API is already JWT-protected |
| `outputs.tf` | `frontend_url`, `backend_url`, `db_private_ip` |

Notes that go in code comments or DECISIONS.md:
- **No Java changes.** The app already reads `DATABASE_URL`, `JWT_SECRET` and
  the other values from env vars (`application.yml`).
- **`SEED_ON_STARTUP=false` in this deployment.** The seed users have the
  password `"password"`, which is fine locally and wrong for a deployment
  holding health data. A demo deployment would flip it on deliberately.
- **Flyway** runs on container start, exactly as it does locally.
- **Shortcut:** the generated DB password is stored in Terraform state. The
  state bucket must be private, versioned and encrypted. Logged in the
  shortcut list.

**Verify.** Terraform isn't installed on this machine. Two options:
1. Install it (`winget install Hashicorp.Terraform`, needs your OK), then run
   `terraform -chdir=infra fmt -check`, `init -backend=false` and `validate`
   locally.
2. Skip local install and let the 6C CI job be the check.

---

## 6C — CI: Terraform job

Add a third job to `.github/workflows/ci.yml` (~15 lines). It runs in
parallel with backend and frontend and never touches a cloud account:

1. `hashicorp/setup-terraform@v3`
2. `terraform -chdir=infra fmt -check -recursive`: a formatting linter
3. `terraform -chdir=infra init -backend=false`: downloads the Google
   provider plugin only, no login and no state bucket
4. `terraform -chdir=infra validate`: checks syntax, references between
   resources and required fields

**Verify.** Push the branch. All three jobs go green on GitHub.

---

## 6D — Docs: AWS → GCP, and record the decision

- `CLAUDE.md`: stack row "Terraform targeting AWS (ECS Fargate + RDS Postgres
  + ALB)" → "Terraform targeting GCP (Cloud Run + Cloud SQL Postgres +
  Secret Manager)".
- `DECISIONS.md`:
  - Stack bullet updated to GCP.
  - New subsection **"Infrastructure (Phase 6)"**: why GCP over AWS (team
    familiarity + smallest surface for this app), private-IP-only database,
    least-privilege service account, secrets never in plain env vars,
    `SEED_ON_STARTUP=false`, flat module layout, CI `validate` with no
    credentials.
  - Shortcut-list rows: DB password lives in Terraform state; frontend served
    by nginx on Cloud Run rather than a CDN; no custom domain, Cloud Armor
    (WAF) or deploy pipeline (CI validates the Terraform but never applies
    it).
- `PRODUCTION.md`: rewrite the AWS-specific parts.
  - Security: KMS → Cloud KMS (CMEK) on Cloud SQL; ALB TLS → Cloud Run managed
    HTTPS; AWS Secrets Manager → Secret Manager.
  - Observability: CloudWatch → Cloud Logging + Cloud Monitoring.
  - Scaling: RDS read replica → Cloud SQL read replica; HikariCP sizing note
    reworded for Cloud SQL tiers.
  - Deployment: point to `infra/` as built; next steps are a Cloud Build or
    GitHub OIDC (Workload Identity Federation) deploy, Cloud Armor, and a
    custom domain.
  - The Tenancy section is cloud-neutral (Postgres RLS) and stays as is.
- `README.md` stack line: "Terraform (AWS target)" → "Terraform (GCP target)".

---

## 6E — README refresh

Rewrite `README.md` so a grader can run, log in and test without reading
anything else first:
- What it does (3 lines) and a feature list mapped to the brief's 9
  requirements, each with where it lives.
- **Run:** `docker compose up --build`, then the URLs (frontend 5173, API
  8080, health check).
- **Logins:** `analyst@example.test`, `broker.a@example.test` (Group A),
  `broker.b@example.test` (Group B); password `password` (local seed only).
- **Try it:** upload `GA_2026-01.csv` as the analyst → Files → Spend →
  Alerts → acknowledge; log in as broker A and confirm Group B is refused.
- **Tests:** `docker compose up -d postgres` then `cd backend && mvn test`
  (40 tests), and the three test matrices by class name.
- **CI** and **Infrastructure** sections pointing to `ci.yml` and `infra/`.
- Docs index (DECISIONS, AI, PRODUCTION) unchanged.

**Left for you:** the `~X h` placeholders in `AI.md § Rough hours spent`.
Only you know the real numbers.

---

## Files touched

- New: `PHASE6_BREAKDOWN.md`, `frontend/nginx.conf.template` (renamed from
  `nginx.conf`), `infra/{versions,variables,apis,network,database,secrets,registry,iam,run,outputs}.tf`
- Changed: `frontend/Dockerfile`, `docker-compose.yml`,
  `.github/workflows/ci.yml`, `CLAUDE.md`, `DECISIONS.md`, `PRODUCTION.md`,
  `README.md`
- No backend Java changes; the 40 backend tests stay as they are.

## Verification summary

1. 6A: `docker compose up --build`, log in, Files page loads through the
   proxy.
2. 6B: `terraform fmt -check` + `validate` locally (if installed) or via CI.
3. 6C: push; backend, frontend and terraform jobs all green.
4. 6D/6E: no `AWS`, `ECS`, `RDS` or `CloudWatch` left in the docs except
   inside the "why GCP over AWS" decision (`grep -rn` check); README
   commands copy-paste and work.
