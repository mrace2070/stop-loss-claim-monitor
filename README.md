# Stop-Loss Claim Monitor

A small full-stack application for a fictional health insurer that sells stop-loss cover to self-funded employers.
Analysts upload monthly claim files, the app tracks each member's spend for the policy year, and it raises alerts as
members get close to their deductible.

> This is a take-home engineering assessment. All data is synthetic.

## Status

Scaffolding in progress. See [`DECISIONS.md`](DECISIONS.md) and [`AI.md`](AI.md) as they are filled in.

## Stack

- **Backend:** Java 21, Spring Boot 3.3, Spring Security, Spring Data JPA, Flyway, PostgreSQL
- **Frontend:** React + TypeScript + Vite + Tailwind, delivered as a Progressive Web App (PWA)
- **Auth:** JWT (role-based: analyst / broker)
- **Tests:** JUnit 5, Mockito, Testcontainers (PostgreSQL), Spring Boot Test / MockMvc
- **Ops:** Docker + docker-compose, GitHub Actions CI, Terraform (AWS target) for IaC

## Running

```bash
docker compose up --build
```

Services:

| Service | Port | What it is |
|---|---|---|
| `postgres` | 55432 | Postgres 16 with a named volume (host port 55432 → container 5432; avoids colliding with a native Postgres on 5432) |
| `backend` | 8080 | Spring Boot API; waits for postgres health |
| `frontend` | 5173 | React PWA served by nginx, proxying `/api` → backend |

Health check once the backend is up: <http://localhost:8080/actuator/health>.

## Documents

- `README.md` — this file: how to run, architecture, what works
- `DECISIONS.md` — key design decisions and the shortcut list
- `AI.md` — how AI tools were used, where they got things wrong, hours spent
- `PRODUCTION.md` — one-page view of what changes for 50 insurers / 5M members / ~100M claim rows a year

## License

Private take-home project; code is shared under no license. Do not reuse without permission.
