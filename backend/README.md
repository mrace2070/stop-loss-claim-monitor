# Backend — stop-loss-monitor

Java 21 + Spring Boot 3.3 service.

## Prerequisites

- Java 21
- Maven 3.9+ (or use the wrapper once added)
- Docker (for `docker compose up` and for the smoke test)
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

The smoke test currently runs against the Postgres from `docker compose`, not an ephemeral Testcontainers container; see the `shortcut:` note in `StopLossMonitorApplicationTests.java` and the matching row in `DECISIONS.md`.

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
| `JWT_SECRET` | dev placeholder | HMAC key; **replace in production** |
| `JWT_EXPIRATION_MINUTES` | `60` | Access-token lifetime |
| `SEED_ON_STARTUP` | `true` | Load reference CSVs at boot |

## Package layout (planned)

```
com.stoploss.monitor
├── config/           # Security, CORS, OpenAPI
├── security/         # JWT filter, user details
├── user/             # Auth + users
├── group/            # Groups, policy years, lasers
├── member/           # Members
├── claim/
│   └── ingest/       # CSV parsers (per TPA), ingest service
├── spend/            # Spend calculator, member-rank endpoint
├── alert/            # Alert state machine, endpoints
├── seed/             # Reference-data loader (policies/lasers/members/users)
└── common/           # Errors, problem+json advice, utilities
```
