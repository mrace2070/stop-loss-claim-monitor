# Frontend — stop-loss-monitor

React + TypeScript + Vite + Tailwind, delivered as a Progressive Web App.

The scope here is intentionally minimal: enough shell to log in, route, hit the API with an auth header, and
install as a PWA. UI depth lives in later phases.

## Prerequisites

- Node 20+
- The backend running on `http://localhost:8080` (either via `docker compose up` from the repo root, or
  `mvn spring-boot:run` in `../backend/`)

## Run locally

```bash
npm install
npm run dev
```

Opens on <http://localhost:5173>. The Vite dev server proxies `/api` → `http://localhost:8080`.

## Build

```bash
npm run build
```

Produces a static bundle in `dist/` (SPA + PWA manifest + service worker). Served by nginx in the Docker image.

## PWA notes

- Manifest + service worker come from `vite-plugin-pwa` (`registerType: 'autoUpdate'`).
- Icons are SVG only in this scaffold. PNG icons for broad OS compatibility are tracked as future work in
  `DECISIONS.md`.
- Offline support is limited to the app shell; API calls still need connectivity. Offline mutations / background
  sync are out of scope for this assessment.

## Structure

```
src/
├── main.tsx            # React entry, providers, SW registration
├── App.tsx             # Routes
├── index.css           # Tailwind entry
├── api/client.ts       # Axios instance with bearer-token interceptor
├── auth/AuthContext.tsx
└── routes/
    ├── Login.tsx
    └── Dashboard.tsx
```

## Build image

```bash
docker build -t stop-loss-monitor-frontend:local .
```
