# Production view (one page)

What would change to run this for 50 insurers, 5M members, and roughly
100M claim rows per year.

## Tenancy

Today: `GroupAccess.assertCanRead(principal, groupId)` runs at the top of
every tenant-scoped service call. Analysts short-circuit; brokers are
checked against the `user_group_access` set resolved at login and embedded
in the JWT claim. Cross-tenant GETs return 403; cross-tenant policy-year
probes on `/spend` return 404 so the id is not enumerable.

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
  has no superuser bypass of RLS; migration runs under a role that does.
- **`EXPLAIN` guardrail test**: a nightly job that runs `/spend` against a
  synthetic 50 000-member group and asserts the plan does not do a
  sequential scan on `claim_version`. Catches a planner regression before
  it hits production latency budgets.

## Security of health data

- **At rest.** RDS Postgres with storage encryption on a KMS customer-
  managed key; snapshots encrypted with the same key; the key policy
  restricts `kms:Decrypt` to the ECS task role and a break-glass admin
  role. S3 buckets for CSV uploads (if we ever persist them) also KMS-CMK
  encrypted with the same key.
- **In transit.** TLS 1.2+ on every hop. ALB terminates with an ACM cert;
  ALB → container uses the VPC's internal TLS listener; RDS requires
  `sslmode=require` on the JDBC URL. HSTS header set by the API.
- **Audit trail.** `alert.acknowledged_by_email` is denormalised at ack
  time so attribution survives an `app_user` delete (the FK is `ON DELETE
  SET NULL`). `claim_file.uploaded_by_user_id` is already present. A
  `app_access_log(user_id, email, action, resource_type, resource_id, at)`
  table is the next step — one INSERT per request from a servlet filter,
  retained 90 days.
- **Secrets.** Not env vars in the task def. `JWT_SECRET`, `DATABASE_*`
  come from AWS Secrets Manager via the ECS `secrets` block; IAM allows
  only the task role to read them, and rotation is scripted (jjwt tolerates
  a short overlap window with a two-key verifier during rotation).
- **PII minimisation.** `member.date_of_birth` is stored because the brief
  seeds it, but no query the current app runs needs it; a Phase-7 view
  masks it to `NULL` for everything but the member profile endpoint
  (which does not yet exist).

## Observability

- **Structured JSON logs** via `logstash-logback-encoder`, shipped to
  CloudWatch Logs with a 90-day retention + lifecycle-to-S3 for the
  one-year audit window. Fields include `request_id`, `user_id`, `role`,
  `group_id`, `route`, `status`, `duration_ms`.
- **Request-id propagation.** A servlet filter reads `X-Request-Id`
  (generates a UUID if missing) and puts it into SLF4J `MDC` for the
  life of the request; every log line carries the id, and the API
  returns it in the response header. Consumers can grep a single request
  across the stack without a trace system.
- **Metrics** via Spring Boot Actuator + Micrometer → CloudWatch EMF.
  Dashboards for p50/p95/p99 latency per route, 4xx/5xx rate, ingest
  throughput (rows/sec), alert-firing count. Alarms on 5xx > 1% over
  5 minutes, p99 > 2 s for 10 minutes, and any Flyway failure event
  (migrations should never fail silently).
- **Slow-query log.** Postgres `log_min_duration_statement = 500ms` plus
  `pg_stat_statements` for top-N analysis; feeds a weekly "slow query"
  report rather than an alarm (too noisy to alarm on individually).

## Scaling

Current path handles the brief's volume comfortably — monthly files of a
few hundred rows, a few thousand members per group, sub-second spend reads.
Scale-up delta, in order of first signal:

1. **Materialised spend table.** Replace the per-request `WITH latest` CTE
   with `member_year_spend (group_id, member_id, policy_year_id,
   spend_cents, laser_cents, last_refreshed_at)`. Refresh at the end of
   every ingest tx (same transaction as the inserts, so a reader never sees
   a stale row for a file that just committed). The Phase 4.1 shortcut
   list already carries this; the signal to pull the trigger is
   `/spend` p95 > 500 ms.
2. **Read replica for `/spend` and `/alerts`.** Writes go to primary;
   reads land on a `@Transactional(readOnly = true)` service whose
   datasource is a dedicated HikariCP pool pointed at the replica. Spring
   `AbstractRoutingDataSource` with a `@ReadReplica` marker makes this a
   per-service annotation, not a URL swap.
3. **Batch inserts.** The Phase 4.1 follow-up: `batchUpdate` the
   claim_version and alert inserts so a 10 000-row upload does one
   round-trip per 500 rows instead of per row. Hard requirement at the
   "optional extras" 200 000-row file; comfortable upgrade before then.
4. **Streamed parse.** For files > 10 MB the full-file-in-memory read is a
   waste; swap to Commons CSV's `CSVParser` on a bounded `InputStream` so
   peak heap tracks a buffer, not a whole file.
5. **Pool sizing.** HikariCP `maximumPoolSize = (cores * 2) + 1` per task.
   An `r6g.large` RDS target has 2 cores, 16 GB, 90 default connections —
   fits ~10 Fargate tasks at 8 connections each with headroom.

## Deployment

Target stack (matches CLAUDE.md's stack row, promised in Phase 6):

- **Compute**: ECS Fargate for the API; two tasks minimum, auto-scaling
  on `TargetTrackingScalingPolicy(ALBRequestCountPerTarget = 50)`.
  Frontend is a static Vite bundle on S3 + CloudFront with a short-TTL
  cache rule for `index.html` and immutable long-TTL for hashed assets.
- **Data**: RDS Postgres 16, Multi-AZ, encrypted, `db.r6g.large` to start,
  automated backups daily, PITR window 7 days.
- **Edge**: ALB with HTTPS listener (ACM cert); WAF v2 attached with the
  AWS managed common rule group + a per-IP rate rule for `/api/auth/login`.
  CloudFront in front of the frontend bucket, with the ALB behind a second
  behaviour on the same distribution.
- **CI/CD**: GitHub Actions (`ci.yml` already lands backend `mvn verify` +
  frontend `npm run build`). A follow-on `deploy.yml` on merge to `main`
  builds the backend image, pushes to ECR, and triggers a CodeDeploy
  blue/green on the ECS service. Blue/green keeps the old task set hot
  during cutover so a rollback is "point traffic back"; redeploy the prior
  task-def revision if a scheduled fault is caught after cutover.
- **Schema**: Flyway runs on container start (same as local), so the
  schema source-of-truth is in-repo and every deploy is a potential
  migration. V1/V2/V3 have run idempotently already; CodeDeploy's health
  check waits for `/actuator/health` to return `UP` before shifting any
  traffic, so a broken migration never gets requests.
- **Secrets**: AWS Secrets Manager (`stoploss/prod/db`, `stoploss/prod/jwt`)
  read by the task role. Rotation scripted; jjwt verifier is wired to
  accept a second key for a rotation window.
- **Infrastructure as code**: Terraform under `infrastructure/` targeting
  AWS. Modules: `network` (VPC + subnets), `db` (RDS + security group),
  `api` (ECS cluster/service/task + ALB), `frontend` (S3 + CloudFront +
  WAF), `ci` (GH OIDC → AWS role for deploys). Not yet written — Phase 6.
