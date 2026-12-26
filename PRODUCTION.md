# Production view (one page)

What would change to run this for 50 insurers, 5M members, and roughly
100M claim rows per year. Target cloud is GCP, matching the Terraform in
`infra/` (see "Infrastructure (Phase 6)" in DECISIONS.md).

## Tenancy

Today: `GroupAccess.assertCanRead(principal, groupId)` runs at the top of
every tenant-scoped service call. Analysts short-circuit; brokers are
checked against their `user_group_access` rows. The JWT carries only the
user's email, role and id. `JwtAuthenticationFilter` reloads the user and
their groups from the database on every request, so revoking a broker's
access takes effect on their next call rather than when the token expires.
Cross-tenant GETs return 403; cross-tenant policy-year probes on `/spend`
return 404 so the id is not enumerable.

Production delta:
- **Postgres row-level security** as defence in depth. The service-layer
  check stays, but each tenant-scoped table (`claim_file`, `claim`,
  `claim_version`, `member`, `policy_year`, `laser`, `alert`) grows a
  policy like
  `USING (group_id = ANY (current_setting('app.group_ids')::bigint[]))`.
  A JWT-validated filter sets `SET LOCAL app.group_ids = …` for every
  request's connection checkout, so even a bug in the service layer that
  forgets to call `assertCanRead` cannot leak another tenant's data.
- **Separate DB roles per plane.** The API service connects as a role that
  has no superuser bypass of RLS; migrations run under a role that does.
- **Cache the per-request user lookup** once request volume makes it show
  up in database load: a short-lived (e.g. 30 s) in-process cache keyed by
  user id keeps the fast-revocation property within that window.
- **`EXPLAIN` guardrail test**: a nightly job that runs `/spend` against a
  synthetic 50 000-member group and asserts the plan does not do a
  sequential scan on `claim_version`. Catches a planner regression before
  it hits production latency budgets.

## Security of health data

- **At rest.** Cloud SQL encrypts storage and backups by default. For
  production, switch to a customer-managed key in Cloud KMS (CMEK) so key
  access is auditable and revocable; the key's IAM grants
  `cloudkms.cryptoKeyEncrypterDecrypter` only to the Cloud SQL service agent.
  Any bucket that ever holds uploaded CSVs uses the same key.
- **In transit.** Cloud Run serves HTTPS only, with Google-managed
  certificates. The backend reaches Cloud SQL over its private IP with
  `sslmode=require`, and the instance enforces `ENCRYPTED_ONLY`. The database
  has no public IP at all (`infra/database.tf`). To do: set
  `server.forward-headers-strategy=framework` so Spring sees Cloud Run's
  forwarded HTTPS and sends its HSTS header (it only does so on requests it
  recognises as secure).
- **Audit trail.** `alert.acknowledged_by_email` is denormalised at ack
  time so attribution survives an `app_user` delete (the FK is `ON DELETE
  SET NULL`). `claim_file.uploaded_by_user_id` is already present. Next
  step: an `app_access_log(user_id, email, action, resource_type,
  resource_id, at)` table written by a servlet filter, plus Cloud Audit Logs
  (Data Access) turned on for Cloud SQL and Secret Manager.
- **Secrets.** `JWT_SECRET` and the DB password live in Secret Manager and
  are referenced by the Cloud Run service, never written into it as plain
  values (`infra/run.tf`). Only the backend's own service account can read
  them, one secret at a time. Rotation: add a new secret version, redeploy;
  JWT rotation needs a verifier that accepts the old and new key for one
  token lifetime.
- **Least privilege.** Each Cloud Run service has its own service account;
  the frontend's has no roles. The default compute service account (project
  Editor) is never used.
- **PII minimisation.** `member.date_of_birth` is stored because the brief
  seeds it, but no query the current app runs needs it; a view that masks
  it to `NULL` for everything but a member-profile endpoint (which does not
  yet exist) is the next step.

## Observability

- **Structured JSON logs.** Cloud Run sends stdout to Cloud Logging and
  parses JSON lines into fields. Switch Logback to JSON
  (`logstash-logback-encoder`) with `request_id`, `user_id`, `role`,
  `group_id`, `route`, `status`, `duration_ms`. Retention 30 days in the
  default bucket, with a log sink to a locked Cloud Storage bucket for the
  one-year audit window.
- **Request-id propagation.** A servlet filter reads `X-Request-Id` (or
  Cloud Run's `X-Cloud-Trace-Context`), puts it in SLF4J `MDC`, and returns
  it in the response header, so a single request can be followed across log
  lines without a tracing system.
- **Metrics.** Cloud Run already reports request count, latency and
  instance count to Cloud Monitoring; Cloud SQL reports CPU, connections and
  disk. Application metrics (ingest rows/sec, alerts fired) go out through
  Micrometer's Stackdriver registry. Alerting policies: 5xx rate > 1% for
  5 minutes, p99 latency > 2 s for 10 minutes, Cloud SQL CPU > 80%, and any
  revision that fails its startup check (usually a failed Flyway migration).
- **Slow queries.** Cloud SQL Query Insights (top queries, waits, plans)
  plus `log_min_duration_statement = 500ms` as a database flag; reviewed
  weekly rather than alerted on.

## Scaling

The current setup handles the brief's volume comfortably — monthly files of
a few hundred rows, a few thousand members per group, sub-second spend
reads. Scale-up steps, in the order the signals are likely to appear:

1. **Materialised spend table.** Replace the per-request `WITH latest` CTE
   with `member_year_spend (group_id, member_id, policy_year_id,
   spend_cents, laser_cents, last_refreshed_at)`, refreshed at the end of
   every ingest transaction, so a reader never sees a stale row for a file
   that just committed. Already on the shortcut list; the trigger is
   `/spend` p95 > 500 ms.
2. **Read replica for `/spend` and `/alerts`.** A Cloud SQL read replica;
   read-only services get a second HikariCP pool pointed at it via Spring's
   `AbstractRoutingDataSource`.
3. **Batch inserts.** `batchUpdate` the `claim_version` and `alert` inserts,
   so a 10 000-row upload costs one round-trip per 500 rows instead of per
   row. Required before a 200 000-row file.
4. **Streamed parse.** For files over 10 MB, parse from a stream with
   Commons CSV instead of reading the whole file into memory.
5. **Connection budget.** Cloud Run scales instances out automatically, and
   each instance opens its own HikariCP pool, so cap `max_instance_count`
   (10 in `infra/run.tf`) × pool size (default 10) below the Cloud SQL
   tier's connection limit. Raise the tier, or add PgBouncer-style pooling,
   before raising the instance cap.
6. **Long uploads off the request path.** Cloud Run requests time out
   (configurable up to 60 minutes). If ingest of very large files gets near
   that, move it to a Cloud Run job triggered by an upload to Cloud Storage
   and let the UI poll for the result.

## Deployment

What `infra/` declares today (validated in CI, not applied):

- **Compute.** Two Cloud Run services: the Spring Boot API (1 vCPU, 1 GiB,
  1–10 instances, one instance kept warm to avoid a cold JVM + Flyway
  start) and the nginx frontend. HTTPS on `*.run.app` URLs.
- **Data.** Cloud SQL Postgres 16, regional (standby in a second zone),
  private IP only, backups with point-in-time recovery, deletion protection.
- **Network.** One VPC and subnet; Cloud Run reaches the database through
  direct VPC egress for private ranges only.
- **Secrets and identity.** Secret Manager for the DB password and JWT
  secret; a dedicated service account per service.
- **Images.** One Artifact Registry Docker repository for both images.
- **Schema.** Flyway runs on container start, same as locally. The startup
  check on `/actuator/health` keeps a new revision from taking traffic
  until migrations finish; a failed migration leaves the previous revision
  serving.
- **Rollback.** Cloud Run keeps every revision; rolling back is moving
  traffic to the previous one (`gcloud run services update-traffic`).
  Schema rollbacks are new forward migrations, never edits to applied ones.

Next steps before real traffic (logged on the shortcut list):

- **Deploy pipeline.** A GitHub Actions job on merge to `main` that
  authenticates to GCP with Workload Identity Federation (no stored keys),
  builds and pushes both images, then runs `terraform apply`. Canary by
  sending a small share of traffic to the new revision first.
- **Edge.** An external HTTPS load balancer with a custom domain and
  managed certificate, Cloud Armor (WAF rules plus a per-IP rate limit on
  `/api/auth/login`), and Cloud CDN for the static frontend.
- **Environments.** Separate projects for staging and production, each with
  its own state prefix and the same Terraform.
