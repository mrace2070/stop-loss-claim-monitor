# Phase 5 — breakdown and sequence

Phase 5 is the **evidence layer**: the test matrices the brief grades on, the
CI pipeline that runs them, and the remaining doc stubs (`PRODUCTION.md`,
`AI.md`). Delivered in six small sub-phases so each one ends green and can be
paused or re-ordered without breaking the ones before it.

## Sequence

```
5A  Test support scaffolding          (prereq for 5B/5C/5D)
 │
 ├──► 5B  Versioning rule matrix      (5 tests)
 │
 ├──► 5C  Alert rule matrix           (4 tests, folds in existing smoke)
 │
 ├──► 5D  Access-control tenancy      (~13 MockMvc tests)
 │
5E  GitHub Actions CI                 (runs 5A+5B+5C+5D in one workflow)
 │
5F  Doc catch-up                      (AI.md + PRODUCTION.md + final DECISIONS)
```

**Hard order:** 5A → 5B → 5C → 5D → 5E → 5F.
**Relaxation:** 5B / 5C / 5D can swap order among themselves once 5A lands;
small `DECISIONS.md` touches can land with each sub-phase, with the big
`PRODUCTION.md` / `AI.md` fill saved for 5F. CI (5E) is intentionally last of
the test work so its first run is green against the full suite.

---

## 5A — Test support scaffolding

**Goal.** Lay the plumbing every later test will reuse. Zero new behaviour;
no new tests. Proves the helpers work by refactoring the one existing
service test onto them.

**Changes.**
- `backend/src/test/java/.../support/JwtTestSupport.java` — `@TestComponent`
  with `bearerFor(String email)` that mints a real JWT through the live
  `JwtService` for a seeded user.
- `backend/src/test/java/.../support/ClaimDbCleanup.java` — one static
  `wipeClaimTables(JdbcTemplate)` method that owns the five-table delete
  inlined in `ClaimFileIngestServiceTest` today.
- `backend/src/test/java/.../support/CsvFixture.java` — tiny builder
  (`tpaOne`, `tpaTwo`) producing CSV bytes shaped exactly like the parsers
  consume.
- `backend/src/test/java/.../ingest/ClaimFileIngestServiceTest.java` — swap
  the inline delete block for `ClaimDbCleanup.wipeClaimTables(jdbc)`.

**Verification.** `mvn -f backend/pom.xml test` — still 16/16 green.

**Docs.** None (internal plumbing).

---

## 5B — Versioning rule matrix

**Goal.** Close the first grading matrix.

**Changes.** `ingest/VersionRuleMatrixTest.java` — 5 methods:

| Method | Setup | Assert |
|---|---|---|
| `newerVersionReplacesOlder` | v1 ($1 000), then v2 ($2 500) | spend reflects only v2 |
| `olderVersionIsIgnored` | v2, then v1 | v1 stored; spend stays at v2; no `claim_row_error` |
| `sameVersionSameValuesIsNoOp` | v1, then same v1 in a 2nd file | `claim_version` count unchanged |
| `sameVersionDifferentValuesIsError` | v1 ($1 000), then v1 ($1 500) | `claim_row_error` with reason mentioning version conflict |
| `reversedVersionCountsAsZero` | v1 paid ($5 000), then v2 with `Status=REVERSED` | spend = $0; v2 row `is_void=true` |

**Verification.** 21 tests green.

**Docs.** Open a "Testing matrix (Phase 5)" subsection in `DECISIONS.md` with
the version-rule row. Retire the shortcut-list row *"Only two ingest tests"*.
Announced before editing.

---

## 5C — Alert rule matrix

**Goal.** Close the alert-rules grading matrix.

**Changes.**
- `alert/AlertRuleMatrixTest.java` — 4 methods:
  - `fireOncePerThreshold` (two files, both past 50%, 1 alert row)
  - `multipleThresholdsInOneFileEachFire` (moved from the ingest smoke)
  - `dropThenRiseDoesNotRefire` (1 → reversal → 3, no re-fire)
  - `laserOverrideFiresAtLaserDeductible` (laser ded wins over group)
- `ingest/ClaimFileIngestServiceTest.java` — remove the moved alert-smoke
  method.

**Verification.** 24 tests green.

**Docs.** Append alert-rule row to the Phase-5 testing subsection in
`DECISIONS.md`. Retire the shortcut-list row *"Only one alert-firing test"*.
Announced before editing.

---

## 5D — Access-control tenancy matrix

**Goal.** Close the third grading matrix (full tenancy, not just one case).

**Changes.** `security/AccessControlMatrixTest.java` — MockMvc + real JWTs
from `JwtTestSupport`. A shared `@BeforeEach` seeds broker-B rows so
cross-tenant ids exist to probe.

- Broker A → group B endpoints → **403** (claim-files list, policy-years,
  spend, alerts, members, claim-file errors by file-id, upload POST,
  acknowledge POST).
- Broker A → own group A happy path → **200** (one assertion per GET).
- Broker A probing analyst-only writes on own group A → **403** (upload,
  acknowledge).
- Analyst for group A with a policy-year id from group B → **404** (blur).

**Verification.** ~37 tests green.

**Docs.** Append access-control row + one-liner on MockMvc-with-real-JWT
choice to `DECISIONS.md`. Announced before editing.

---

## 5E — CI on GitHub Actions

**Goal.** Close brief requirement 8.

**Changes.** `.github/workflows/ci.yml`:
- `backend` job on `ubuntu-latest`, `postgres:16-alpine` service, Java 21
  temurin, cache `~/.m2`, `mvn -B -f backend/pom.xml verify` with env for the
  service URL + a CI-only `JWT_SECRET`.
- `frontend` job on `ubuntu-latest`, Node 20, cache `~/.npm`,
  `npm ci --prefix frontend` + `npm run build --prefix frontend`.

**Verification.** Push to a throwaway branch; both jobs green. Fix the
workflow if a step flakes; do **not** mark tests as flaky.

**Docs.** New "CI (Phase 5)" subsection in `DECISIONS.md`. Update the
shortcut-list row *"Smoke test uses the compose Postgres, not Testcontainers"*
to note CI now runs against a GH-provided service. Announced before editing.

---

## 5F — Doc catch-up

**Goal.** Fill the remaining doc stubs.

**Changes.**
- `AI.md` — fill **Tools and setup**, carry **"Where AI got it wrong"**
  entries collected during 5A–5E, add **What was deliberately not handed to
  AI**, and **Rough hours spent**.
- `PRODUCTION.md` — fill **Tenancy**, **Security of health data**,
  **Observability**, **Scaling**, **Deployment** (one section at a time,
  each announced).
- `DECISIONS.md` — final tidy pass so the Phase-5 subsections read as one
  clean block and the shortcut list has no stale rows.

**Verification.** Every section in CLAUDE.md's "Required docs" line has
non-stub content.

---

## What this whole phase skips

- **Terraform** (brief req 9) → Phase 6.
- **README refresh** → Phase 6, once the submission is one-command runnable
  from a clean clone.
- **Frontend unit tests (Vitest / RTL)** — not graded.
- **Load generator / EXPLAIN-assertion test** (Phase 4.1 follow-up) — stays
  on the shortcut list; Phase 7 if we revisit.
- **Testcontainers on Windows local dev** — CI uses a GH service; local
  shortcut row stays.
- **Mutation testing / coverage report** — not graded.
