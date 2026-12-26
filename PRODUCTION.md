# Production view (one page)

What changes to run this for 50 insurers, 5M members and ~100M claim rows a
year, on GCP (matching `infra/`; see "Infrastructure (Phase 6)" in DECISIONS.md).

## Tenancy

Today `GroupAccess.assertCanRead` runs at the top of every tenant-scoped
service call, and the user's groups are reloaded from the database on every
request, so revoking access works on the next call.
- **Postgres row-level security** as a second line: each tenant table gets a
  policy on `group_id = ANY(current_setting('app.group_ids'))`, set per
  request. A service bug that skips the check still can't leak another tenant.
- **Separate DB roles:** the API role can't bypass RLS; only migrations can.
- **One tenant id above group** (`insurer_id`) on every table once there are
  50 insurers, so one insurer's analysts can't see another's groups.

## Security of health data

- **At rest:** Cloud SQL with a customer-managed Cloud KMS key (CMEK), on
  backups too; key access is audited and revocable.
- **In transit:** HTTPS only on Cloud Run; the database has no public IP and
  enforces TLS. To do: `server.forward-headers-strategy=framework` so Spring
  sends HSTS behind Cloud Run.
- **Secrets:** DB password and JWT key in Secret Manager, readable only by the
  backend's own service account. JWT rotation needs two valid keys for one
  token lifetime.
- **Audit:** uploads and acknowledgements already record who did them. Add an
  access log of who read which group's data, plus Cloud Audit Logs on Cloud
  SQL and Secret Manager.
- **Less PII:** no screen needs `date_of_birth`; mask it outside a future
  member-detail view.

## Observability

- JSON logs to Cloud Logging with request id, user, group, route, status and
  duration; one-year archive in a locked bucket.
- Cloud Monitoring alerts: 5xx > 1%, p99 > 2 s, Cloud SQL CPU > 80%, and any
  revision failing its startup check (usually a failed migration).
- App metrics through Micrometer: rows ingested per second, rows rejected,
  alerts fired. Query Insights for slow SQL.

## Scaling

The brief's volume is small. In the order the signals would appear:
1. **Spend read model:** a `member_year_spend` table updated inside the ingest
   transaction, replacing the per-request aggregate once `/spend` p95 > 500 ms.
2. **Batch inserts** (`batchUpdate`) and a streamed CSV parse before files
   reach ~200k rows.
3. **Read replica** for `/spend` and `/alerts`.
4. **Connection budget:** Cloud Run instances × pool size must stay under the
   Cloud SQL limit; raise the tier or add pooling before raising instances.
5. **Very large files off the request path:** upload to Cloud Storage, ingest
   in a Cloud Run job, let the UI poll.
6. **Partition `claim_version`** by policy year once it passes ~100M rows.

## Deployment

`infra/` declares it (validated in CI, never applied): two Cloud Run
services, regional Cloud SQL with backups and point-in-time recovery, Secret
Manager, Artifact Registry. Flyway runs at start-up and the startup check
holds traffic until it finishes. Rollback is moving traffic to the previous
revision; schema changes only go forward.

Before real traffic:
- **Pipeline:** GitHub Actions → GCP through Workload Identity Federation (no
  stored keys): build, push, `terraform apply`, then a small canary share.
- **Edge:** load balancer with a custom domain, Cloud Armor (WAF and a rate
  limit on login), Cloud CDN for the frontend.
- **Environments:** separate staging and production projects, same Terraform.
