# Backend — stop-loss-monitor

Java 21 + Spring Boot 3.5 service.

## Prerequisites

- Java 21
- Maven 3.9+
- Docker (for `docker compose up` and for the tests)
- Postgres 16 running on `localhost:55432` with database `stoploss`, user `stoploss`, password `stoploss` —
  easiest is `docker compose up -d postgres` from the repo root (the host port is 55432 to avoid colliding
  with a native Postgres already listening on 5432 on some Windows dev boxes).

## Run locally

```bash
mvn spring-boot:run
```

Health check: <http://localhost:8080/actuator/health>

## Tests

```bash
docker compose up -d postgres
mvn test
```

60 tests run against the compose Postgres (not an ephemeral Testcontainers container; see the shortcut list in `DECISIONS.md`). The root `README.md` lists the rule-matrix classes and what each proves.

## Build image

```bash
docker build -t stop-loss-monitor:local .
```

## Environment variables

| Name | Default | Purpose |
|---|---|---|
| `DATABASE_URL` | `jdbc:postgresql://localhost:55432/stoploss` | JDBC URL |
| `DATABASE_USERNAME` | `stoploss` | DB user |
| `DATABASE_PASSWORD` | `stoploss` | DB password |
| `SERVER_PORT` | `8080` | HTTP port |
| `JWT_SECRET` | public dev fallback | HMAC key. The backend refuses to start with the fallback when `SEED_ON_STARTUP=false`, so a real deployment must set it |
| `JWT_EXPIRATION_MINUTES` | `60` | Access-token lifetime |
| `SEED_ON_STARTUP` | `true` | Load reference CSVs at boot |

## Package layout

```
com.stoploss.monitor
├── config/          SecurityConfig: JWT filter chain, 401 entry point
├── security/        JwtService, JwtAuthenticationFilter, GroupAccess (tenancy check)
├── user/            AuthController (login, /me), AppUser
├── group/           Employer groups (list filtered by the caller's access)
├── policy/          Policy years per group
├── member/          Members per group (paged)
├── ingest/          Upload endpoint, ClaimFileIngestService (one transaction per file)
│   └── parser/      TpaOneParser, TpaTwoParser (chosen by header)
├── claim/           ClaimFile and ClaimRowError entities and repositories
├── spend/           SpendCalculator (plain rules), SpendService, endpoint
├── alert/           AlertEvaluator (plain rules), AlertService, list and acknowledge
├── seed/            SeedLoader: reference CSVs and the three demo users
└── common/error/    GlobalExceptionHandler (RFC 7807 problem JSON)
```

Diagrams of the runtime, upload pipeline, data model and deployment: [`docs/architecture.html`](../docs/architecture.html).
