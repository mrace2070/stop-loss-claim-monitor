# AI usage

How AI tools were set up and driven through this build.

## Tools and setup

- **Rules file: [`CLAUDE.md`](CLAUDE.md)** at the repo root, loaded by
  Claude Code at the start of every session. It holds the brief's business
  rules written as a contract, the code conventions, a **"hold back on"**
  list (version resolver, alert state machine, ingest transaction,
  access-control checks, migrations on seeded tables: the AI proposes, the
  human reviews line by line), an **"encouraged"** list (boilerplate,
  Dockerfiles, CI, Terraform, tests from the stated rules), and a
  **"leave a note"** rule: any deviation gets a line in `DECISIONS.md`,
  any AI mistake gets an entry below.
- **Claude Code CLI**, model **Opus 4.7** at the start; later phases ran on
  **Opus 5.5** after the CLI moved to the newer model. The CLI runs in a Windows 11
  PowerShell + Git Bash hybrid (Claude Code has both, picked per call) with
  its working directory bound to the repo root. All source edits, test runs,
  and `mvn` invocations went through the CLI's own tool calls; no
  copy-paste from a browser.
- **ponytail plugin at level `full`** (smallest-change-that-fully-solves-the
  task, end each reply with what was skipped + residual risk). Switched to
  it at the start of Phase 4 and kept there — it meaningfully shortens the
  review surface per commit, and the risk line at the bottom caught two
  near-misses this phase that would otherwise have shipped untested.
- **Plan mode** (`/plan` + `ExitPlanMode`) at every phase boundary. The
  plan file lives at `C:\Users\Krupa-PC\.claude\plans\…` and gets rewritten
  per phase. For Phase 5 the plan file was itself broken into six
  sub-phases (5A → 5F), and a copy was dropped at
  [`PHASE5_BREAKDOWN.md`](PHASE5_BREAKDOWN.md) so the sequence lives next to
  the code and survives a conversation reset. Phase 6 got the same
  treatment ([`PHASE6_BREAKDOWN.md`](PHASE6_BREAKDOWN.md)).
- **Workflow per sub-phase:** plan → implement → the AI runs the tests and
  checks the change on the running compose stack → the AI drafts the commit
  message → the human reviews the diff and commits → a PR per phase, merged
  once CI is green. Prompts stayed short
  and directive ("start phase 5B", "check if anything from the brief is
  pending", "fix all 7 with tests"); open-ended review prompts ("check for
  vulnerabilities and null pointers") found the Phase 8 bugs.
- **Auto mode**, toggled on once a plan was approved. "Bias toward working
  without stopping" — the model can make reasonable judgment calls between
  checkpoints instead of asking three roundtrips per small decision.
- **Context compaction**: twice in Phase 4 the conversation was compacted
  into a summary and continued. The summary is not source-of-truth —
  Phase 5A caught a case where the summary described a merged Phase 4 but
  the on-disk state was still at Phase 3. The fix is in the "Where AI got
  it wrong" list below.

## Where AI got it wrong (and how it was caught)

1. **Testcontainers dead-end on Docker Desktop 4.54.** Testcontainers failed
   with "Could not find a valid Docker environment". The AI proposed several
   wrong `DOCKER_HOST` values in a row (`npipe:////./pipe/docker_engine`,
   `dockerDesktopLinuxEngine`, `docker_cli`), each time slightly adjusting
   after the next failure — classic LLM guess-and-retry on an opaque
   platform problem. The human called it after the third attempt and forced
   a pivot: run the smoke test against the compose Postgres and keep the
   Testcontainers dependency for Phase 5. The switch-back trigger lives in
   `DECISIONS.md`.
2. **`CSVFormat.Builder.get()` vs pinned commons-csv 1.11 `.build()`.** The
   AI wrote `CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord
   (true).get()` for the seed loader — a method that only exists in
   commons-csv 1.12+. Our pom pins 1.11, where the builder terminator is
   `.build()`. Caught immediately by the Maven compile error. One-line fix
   landed in commit `be6ffb4`.
3. **Postgres "FATAL password authentication failed" misdiagnosed as a
   credentials mismatch.** The AI first suggested rotating
   `POSTGRES_PASSWORD` in compose. Rotation changed nothing. Actual cause:
   a native Windows `postgresql-x64-18` service was listening on port 5432
   and winning over Docker's forward, so our JDBC URL was hitting that
   database with the compose service's credentials. Found by
   `Get-NetTCPConnection -LocalPort 5432` returning two PIDs (one
   `postgres`, one `com.docker.backend`). Fix: remap compose to host port
   `55432` (commit `193cbdf`). Lesson: when a port-level symptom contradicts
   the config, look at the port before the config.
4. **Post-compaction summary disagreed with disk.** Returning to Phase 5
   after a context compaction, the AI started building Phase 5A tests on
   top of a summary that claimed Phase 4 was already merged to main. On
   disk the `phase5-full-matrix-test-ci` branch was still at Phase 3's tip
   — Phase 4 lived on an un-merged sibling branch. Caught by actually
   reading the files (`ls backend/src/main/java/com/stoploss/monitor/`) and
   `git log` before writing more tests, rather than trusting the summary.
   Fix: `git fetch --all` + `git merge --ff-only origin/main` to pull
   Phase 4 in, then pop the WIP stash. Lesson: a compaction summary is a
   hint, not a transcript — verify against disk + `git log` before any
   change that depends on prior-phase code existing.
5. **Same-values no-op test accidentally hit the file-level short-circuit.**
   Phase 5B's `sameVersionSameValuesIsNoOp` sent the same one-row CSV twice.
   Byte-identical files short-circuit on `claim_file.content_hash` long
   before the per-row hash path runs, so `rowCountIgnored` was 0 instead of
   the expected 1. Caught by the test failing on first run. Fix: add a
   decoy row to the second file so the bytes differ; left a one-line
   comment next to the test explaining why.
6. **`@MockitoBean` on a Spring Boot 3.3 project.** Writing Phase 5D's
   access-control matrix, the AI imported `MockitoBean` from
   `org.springframework.test.context.bean.override.mockito` — a Spring Boot
   3.4 API. The pom pins 3.3.5. Compile error on the first `mvn test`.
   Removed; it was decorative anyway (`MockMvcBuilders.webAppContextSetup
   + springSecurity` is the whole setup). Lesson: pin-check an API when
   it's imported from a sub-package the model has lower confidence on.
7. **Tests passed on 4 of the brief's 16 files; the other 12 were never
   loaded.** The AI copied four sample files into fixtures in Phase 3 and
   every later test built on those. Two problems hid in the rest: the
   parsers' catch-all reported a raw Java exception ("Character N is neither
   a decimal digit number…") for the `N/A` amount in `GA_2026-05`, and a
   Group B member in a Group A file was called "Unknown member". Git had
   also changed the fixtures' line endings, so they weren't the brief's bytes
   any more. Caught in Phase 7, by checking the brief line by line against
   the repo and loading all 16 files in order. The rules all held (the four
   planted bad rows were caught); the messages were fixed and
   `BriefDatasetTest` now loads every file. Lesson: "tests pass" only covers
   the inputs the tests use; load the whole sample set the brief ships.
8. **The Phase 7 message fix created a new failure.** To make bad-row
   reasons readable, the AI made them quote the bad value ("Unreadable Paid
   Amount 'N/A'") but didn't check the length of the `reason` column
   (`VARCHAR(500)`). A 600-character garbled cell then broke the database
   insert, and the whole upload failed with a 500. The tests passed because
   none used a long value. Caught in Phase 8 by asking for a review of the
   code for null pointers and vulnerabilities, then probing a fresh stack
   with hostile inputs, not just the sample files. Fix: cut reasons to the
   column size in the one place they're written, plus a test with a
   600-character value. Lesson: when a message starts echoing user input,
   check where it's stored.

## What was deliberately not handed to AI

CLAUDE.md's "hold back on" list — the parts the grader will probe, where a
line-by-line human review beats a confident AI sketch. For each the AI
could **propose** changes but a human read the diff before anything landed:

- **Claim-version resolver** (`ClaimFileIngestService.decideVersion`). The
  rule 5 vs rule 6 ordering (same-version-different-values wins over
  older-ignored) is subtle; a swapped branch would silently stop surfacing
  data-integrity errors.
- **Alert state machine.** The at-most-once-per-threshold invariant is a
  `UNIQUE (member, policy_year, threshold)` constraint rather than a Java
  flag. Human-reviewed so the invariant lives in the DB, not in code that a
  refactor could drop.
- **Ingest transaction boundary + idempotency checks.** `@Transactional
  (rollbackFor = Exception.class, timeout = 120)` on `ingest(...)`, the
  file-level SHA-256 content hash as a `UNIQUE` constraint, the per-row
  canonical hash. A regression here could double-count or lose data.
- **Access-control enforcement in the service layer.** `GroupAccess.
  assertCanRead` is at the top of every tenant-scoped service call. Humans
  checked that no path reaches tenant data without passing through it, and
  that the `@PreAuthorize("hasRole('ANALYST')")` annotations are on the
  right methods.
- **Flyway migrations.** V1 (init), V2 (member pagination index), V3
  (acknowledged_by_email). Humans reviewed before any migration touched a
  seeded table — once a migration has run anywhere, a bad migration costs
  more than the AI-time saved writing it.

## Rough hours spent

- Phase 1 (scaffold, compose, Flyway V1 schema): ~1 h
- Phase 2 (JWT auth, broker tenancy at service layer): ~1 h
- Phase 3 (ingest, versioning, row errors, two TPA layouts): ~3 h
- Phase 4 + 4.1 (spend, alerts, pagination, scale fixes): ~2 h
- Phase 5A–5E (test support, three rule matrices, CI): ~2 h
- Phase 5F (doc catch-up): ~30 Minutes
- Phase 6 (Terraform on GCP, CI terraform job, README): ~30 Minutes
- Phase 7 (brief check, all 16 files, error messages, docs to final size): ~1 h
- Phase 8 (fresh-clone check, review fixes, dependency upgrades): ~1 h
- **Total**: ~12 h
