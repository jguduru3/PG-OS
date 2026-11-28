# Deploy PG Control on Google Cloud

Architecture (all in **asia-south1 / Mumbai**, so data stays in India):

```
 Users ──HTTPS──> [Global HTTPS Load Balancer + Cloud Armor]          (optional, domain.sh)
                    │  /api/*, /internal/*, /actuator/*      │  everything else
                    ▼                                         ▼
     [Cloud Run: pgcontrol-api]                    [Cloud Run: pgcontrol-web]
      Spring Boot, 2 vCPU / 2 GiB, 1–4 inst.        nginx + React app (owner/staff + tenant)
       │             │              ▲               0–4 instances, 1 vCPU / 256 MiB
 Direct VPC egress  GCS volume   Cloud Scheduler 00:05 IST (monthly invoices)
       │            /data (photos)
 [Cloud SQL PostgreSQL 16] private IP only, daily backups (14 kept) + point-in-time recovery
       ▲
 [Secret Manager] DB password, JWT secret, ID encryption key, job/admin tokens
```

Without a domain the two services get their own `run.app` URLs: the web app calls the API across origins and CORS is set to the web URL automatically. With a domain both sit behind one HTTPS address (same origin, no CORS needed).

## What you need

- A GCP project with billing enabled, and Owner (or Editor + Security Admin) on it.
- Nothing installed locally: everything runs in **Cloud Shell** (console.cloud.google.com → the `>_` icon).

## First deployment (about 20 minutes, mostly Cloud SQL creation)

1. Open Cloud Shell, upload `PG-Control-Complete.zip` (⋮ menu → Upload), then:
   ```bash
   unzip PG-Control-Complete.zip && cd pg-control
   PROJECT_ID=your-project-id ./deploy/gcp/deploy.sh
   ```
   It deploys the API first, then the web app, then points the API's WhatsApp links and CORS at the web URL.
2. At the end it prints **Open the app: https://pgcontrol-web-….run.app** and the API URL. Open the app on a phone and tap *Register your PG* to create the owner account.
3. Optional demo data (Sri Rama PG, 3 floors, tenants, rent, food, requests):
   ```bash
   API=https://pgcontrol-api-….run.app python3 tools/seed_demo.py   # owner 9000012345 / PIN 4826
   ```
4. **Back up the encryption key** (needed to read stored ID digits if anything is ever restored elsewhere):
   ```bash
   gcloud secrets versions access latest --secret=pgcontrol-id-key
   ```
   Keep it in your password manager, offline.

By default the script packages the exact builds that passed all tests: `backend/dist/pg-control-1.0.0.jar` and `frontend/dist/`. To build both from source in Cloud Build (Maven + npm): `BUILD=source PROJECT_ID=... ./deploy/gcp/deploy.sh`.

## Your own domain with HTTPS (recommended before going live)

```bash
DOMAIN=app.yourpg.in PROJECT_ID=your-project-id ./deploy/gcp/domain.sh
```
Add the printed IP as an `A` record at your DNS provider. The Google-managed certificate turns active 15–60 minutes later. This also:
- adds Cloud Armor: login endpoints throttled to 20 requests/minute per IP, SQL-injection and XSS rules;
- routes `/api/*`, `/internal/*`, `/actuator/*` to the API and everything else to the web app;
- makes both Cloud Run services reachable only through the load balancer;
- switches WhatsApp links to your domain and the web app to same-origin API calls.

Afterwards always deploy with `DOMAIN=app.yourpg.in` set.

## Updating to a new version

Replace the folder with the new zip and run the same `deploy.sh` command. Secrets, database and uploads are kept; Flyway applies any new migrations on start; Cloud Run switches traffic only when the new revision is healthy.

Roll back: `PROJECT_ID=... ./deploy/gcp/ops.sh revisions` then `ops.sh rollback <revision>`.

## Day-to-day support (`deploy/gcp/ops.sh`)

| Task | Command |
|---|---|
| Health and URL | `ops.sh status` |
| Recent logs | `ops.sh logs 200` (or Logs Explorer: logs are JSON with `severity` and `requestId`) |
| Owner forgot PIN | verify the owner by phone, then `ops.sh owner-pin-reset 98XXXXXXXX`, and send them the link (valid 24 h) |
| Staff forgot PIN | owner/manager uses the app: `POST /api/staff/{id}/reset-pin` |
| Run invoices now | `ops.sh run-invoices` (safe to repeat) |
| Backup now / list | `ops.sh backup-now`, `ops.sh backups` |
| More capacity | `ops.sh scale 1 8`, or a larger DB: `gcloud sql instances patch pgcontrol-db --tier=db-custom-2-7680` |

Prefix each with `PROJECT_ID=...` (and `DOMAIN=...` once domain.sh has run).

## Sizing

| | Pilot (default) | Growth |
|---|---|---|
| Cloud Run API | 2 vCPU, 2 GiB, min 1 / max 4 | min 2 / max 8 |
| Cloud Run web | 1 vCPU, 256 MiB, min 0 / max 4 | min 1 |
| Cloud SQL | db-custom-1-3840, zonal | db-custom-2-7680, `DB_HA=regional` |
| Handles (from the stress test) | ~1,000 PGs / 50,000 tenants | several thousand PGs |

Use the GCP pricing calculator for current costs in asia-south1. The always-on minimum instance and the Cloud SQL instance are the main fixed costs.

## Recommended monitoring (Cloud Monitoring → Alerting)

- Cloud Run: 5xx request ratio > 1% for 5 min; request latency p95 > 1 s.
- Cloud SQL: CPU > 80% for 10 min; disk > 80%; connections > 80.
- Uptime checks on `https://<domain>/actuator/health/readiness` (API) and `https://<domain>/healthz` (web).
- Cloud Scheduler job `pgcontrol-invoices` failed.

## Notes and limits

- The scripts were dry-run end to end against a simulated `gcloud` (every step, re-run idempotency, rendered Cloud Run YAML validated), and the container settings were run for real locally (gcp profile, health probes, JSON logs, scheduler and support endpoints). They have not been run against a live GCP project from here, so the first run in your project is the real test: organisation policies (for example blocking `allUsers` or external IPs) or regional quotas can stop a step; the script prints which one.
- Invite, tenant-app and receipt links point to `APP_PUBLIC_BASE_URL` (`/join`, `/t/<token>`, `/receipts/<id>`), which deploy.sh sets to the web app's address.
- Request photos live in the private bucket and are only served through the API to the right tenant/staff.
