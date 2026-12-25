# AI usage

How AI tools were set up and driven through this build.

## Tools and setup

_To be filled in Phase 7._

## Where AI got it wrong (and how it was caught)

1. **Testcontainers dead-end on Docker Desktop 4.54.** Testcontainers failed with "Could not find a valid Docker
   environment". The AI proposed several wrong `DOCKER_HOST` values in a row
   (`npipe:////./pipe/docker_engine`, `dockerDesktopLinuxEngine`, `docker_cli`), each time slightly adjusting
   after the next failure — classic LLM guess-and-retry on an opaque platform problem. The human called it after
   the third attempt and forced a pivot: run the smoke test against the compose Postgres and keep the
   Testcontainers dependency for Phase 5. The switch-back trigger lives in `DECISIONS.md`.
2. **`CSVFormat.Builder.get()` vs pinned commons-csv 1.11 `.build()`.** The AI wrote `CSVFormat.DEFAULT.builder()
   .setHeader().setSkipHeaderRecord(true).get()` for the seed loader — a method that only exists in
   commons-csv 1.12+. Our pom pins 1.11, where the builder terminator is `.build()`. Caught immediately by the
   Maven compile error. One-line fix landed in commit `be6ffb4`.
3. **Postgres "FATAL password authentication failed" misdiagnosed as a credentials mismatch.** The AI first
   suggested rotating `POSTGRES_PASSWORD` in compose. Rotation changed nothing. Actual cause: a native
   Windows `postgresql-x64-18` service was listening on port 5432 and winning over Docker's forward, so our
   JDBC URL was hitting that database with the compose service's credentials. Found by
   `Get-NetTCPConnection -LocalPort 5432` returning two PIDs (one `postgres`, one `com.docker.backend`). Fix:
   remap compose to host port `55432` (commit `193cbdf`). Lesson: when a port-level symptom contradicts the
   config, look at the port before the config.

## What was deliberately not handed to AI

_To be filled in Phase 7._

## Rough hours spent

_To be filled in Phase 7._
