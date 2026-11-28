# PG Control — Better Paying Guest Management

Two separately built, separately deployed apps in one repository:

| Folder | What | Stack |
|---|---|---|
| `backend/` | REST API for all 15 modules in the client demo guide | Spring Boot 4.1, Java 21, PostgreSQL 16, Flyway |
| `frontend/` | Owner/staff app + tenant app (one PWA, glass UI following the demo layout) | React 19, Vite, TypeScript, TanStack Query |
| `deploy/` | Google Cloud (Cloud Run ×2 + Cloud SQL) scripts, nginx, backups | bash, gcloud |
| `docs/` | Architecture, API, GCP deploy guide, stress-test report | |
| `tools/seed_demo.py` | Loads the demo PG ("Sri Rama PG") through the API | Python |

## Run it

**Google Cloud (production):** see [docs/DEPLOY-GCP.md](docs/DEPLOY-GCP.md).
```bash
PROJECT_ID=your-project ./deploy/gcp/deploy.sh                       # two run.app URLs
DOMAIN=app.yourpg.in PROJECT_ID=your-project ./deploy/gcp/domain.sh  # one HTTPS domain
```

**One machine (office PC / VM / demo laptop):**
```bash
cp .env.example .env        # fill in the secrets (commands to generate them are inside)
docker compose up -d --build
API=http://localhost:8088 python3 tools/seed_demo.py   # optional demo data
```
Open `http://<machine-ip>:8088` on phones on the same Wi-Fi. Demo owner login: **9000012345 / PIN 4826**.

**Developing:**
```bash
cd backend  && mvn spring-boot:run                       # API on :8080 (needs Postgres, see application.yml)
cd frontend && npm install && npm run dev                # UI on :5173, calls the API at public/config.js (allow it via APP_CORS_ORIGINS)
```

## Tested

| Suite | Result |
|---|---|
| `backend/tests/api_test.py` — functional, every module, roles, tenant isolation | 139 / 139 |
| `backend/stress/concurrency_test.py` — double payments, bed races, receipt numbering | 26 / 26 |
| `backend/stress/` k6 — per-module load (see report) | see [STRESS-TEST-REPORT](docs/STRESS-TEST-REPORT.md) |
| `frontend/e2e/run.mjs` — browser end-to-end, owner + tenant flows, en/te/hi | 38 / 38 |

## CI/CD

| Workflow | When | What |
|---|---|---|
| `.github/workflows/ci.yml` | every push to `main` and every PR | builds API + web, runs API, race-condition and browser e2e suites against Postgres 16, builds both Docker images |
| `.github/workflows/deploy.yml` | after CI passes on `main`, `v*` tags, or by hand | publishes `ghcr.io/<owner>/pg-os-api` and `pg-os-web` images; if `GCP_PROJECT_ID` (variable) and `GCP_WORKLOAD_IDENTITY_PROVIDER` / `GCP_SERVICE_ACCOUNT` (secrets) are set, rolls out to the Cloud Run services created by `deploy/gcp/deploy.sh`, gated by the `production` environment |
| `.github/dependabot.yml` | weekly | dependency update PRs (Maven, npm, Actions, Docker) |

Prebuilt, tested artifacts: `backend/dist/pg-control-1.0.0.jar` (+ `.sha256`) and `frontend/dist/`.

More: [Architecture](docs/ARCHITECTURE.md) · [API](docs/BACKEND-API.md)

## Screens

| Owner home | Rent | Beds | Insights |
|---|---|---|---|
| ![](docs/screenshots/13-home.jpg) | ![](docs/screenshots/08-rent.jpg) | ![](docs/screenshots/15-beds.jpg) | ![](docs/screenshots/21-insights.jpg) |
| **Profile** | **Telugu** | **Tenant app** | **Login** |
| ![](docs/screenshots/22-profile.jpg) | ![](docs/screenshots/23-home-telugu.jpg) | ![](docs/screenshots/09-tenant-home.jpg) | ![](docs/screenshots/01-login.jpg) |
