# PG Control — backend

Spring Boot 4.1 (Java 21) + PostgreSQL 16 API for running paying-guest (PG) hostels: rent, receipts, beds, tenants, food, expenses, requests, wishes, staff, insights and a tenant app — in English, Telugu and Hindi.

Built from the *PG Control client demo guide*; every screen in that guide maps to an API below.

## Deploy

- **Google Cloud (Cloud Run + Cloud SQL):** see [DEPLOY-GCP.md](DEPLOY-GCP.md) — one command from Cloud Shell: `PROJECT_ID=... ./deploy/gcp/deploy.sh`.
- **Ready-built app:** `dist/pg-control-1.0.0.jar` (+ `.sha256`) is the exact build that passed every test below. Run anywhere with Java 21: `java -jar dist/pg-control-1.0.0.jar` plus the env vars in `.env.example`.

## Run it locally / on an office PC

```bash
cp .env.example .env              # fill in the secrets (commands are in the file)
docker compose up -d --build      # app on :8080, Postgres, nightly backups to ./backups
curl localhost:8080/api/auth/register -H 'Content-Type: application/json' \
  -d '{"pgName":"Sri Rama PG","ownerName":"Rama Rao","mobile":"9876543210","pin":"4826","language":"te"}'
```

Without Docker: Java 21, Postgres 16, then `mvn package && java -jar target/pg-control-1.0.0.jar` with the env vars from `.env.example` plus `DB_URL`, `DB_USER`, `DB_PASSWORD`. Flyway creates the schema on first start.

**Cloud**: put `deploy/nginx.conf` (TLS + rate limits) in front of port 8080, run with `SPRING_PROFILES_ACTIVE=prod` (the Docker image does this), scrape Prometheus on the private port 8081.
**Office PC / offline**: the same `docker compose up -d` works without internet; staff open `http://<pc-ip>:8080` on the PG's Wi-Fi.

## Modules and endpoints

| Module (guide page) | Main endpoints |
|---|---|
| Auth & onboarding | `POST /api/auth/register`, `/login` (mobile + PIN), `/accept-invite`, `/tenant` (magic link) |
| Settings, brand, language, add-ons | `GET/PUT /api/settings`, `PUT /api/settings/features/{FOOD\|WISHES\|ID_REGISTER\|MULTI_PROPERTY\|GST_INVOICING\|OFFERS}` |
| Properties, rooms, beds | `GET/POST /api/properties`, `POST /api/properties/{id}/rooms`, `GET /api/properties/{id}/beds` (colour board), `GET /api/beds/empty` |
| Tenants | `POST/GET /api/tenants`, `/search?q=`, `/{id}/notice`, `/{id}/move-out`, `/{id}/app-link`, `/import` (Excel, dry-run then commit), `/export`, `/import-template` |
| Rent | `GET /api/invoices`, `GET /api/invoices/summary?month=`, `POST /api/invoices/{id}/mark-paid`, `GET /api/payments/pending`, `POST /api/payments/{id}/confirm\|reject`, `GET /api/invoices/reminders`, `/invoices/{id}/html` (UPI link) |
| Receipts & HRA | `GET /api/receipts` (paged, all receipts), `GET /api/receipts/{id}/html`, `/api/tenants/{id}/receipts`, `/api/tenants/{id}/hra?fy=2026-27` (+ `/html`) |
| ID register | `POST /api/tenants/{id}/id-verification`, `GET /api/properties/{id}/police-register` (+ `/html`) |
| Food | `GET /api/food/plates`, `GET/PUT /api/food/menu`, `POST/GET /api/food/purchases`, `GET /api/food/cost-per-plate` |
| Expenses | `POST/GET /api/expenses`, `/by-category` |
| Requests | `GET /api/requests`, `POST /{id}/start\|done\|reopen`, `/{id}/history`, `/{id}/photo`, `/{id}/reply` |
| Wishes | `GET /api/wishes/today`, `GET/PUT /api/wishes/festivals` |
| Staff & roles | `GET/POST /api/staff`, `PATCH /api/staff/{id}`, `POST /api/staff/{id}/reinvite` |
| Owner home & insights | `GET /api/dashboard`, `GET /api/insights`, `GET /api/insights/series?months=6` |
| Audit log | `GET /api/audit` (owner and manager, includes who did it; append-only table) |
| Partner offers | `GET /api/offers`, `POST/DELETE /api/offers/{id}/consent` |
| Tenant app | `/api/tenant-app/me`, `/invoices`, `/invoices/{id}/claim`, `/receipts`, `/hra`, `/menu`, `/meals`, `/requests` |

Every list endpoint takes `propertyId` (the property switcher) or covers all the user's PGs when it is left out. Errors are RFC 7807 `problem+json` with a stable `code` (e.g. `BED_OCCUPIED`, `CLAIM_PENDING`, `FEATURE_DISABLED`).

## Design decisions worth knowing

- **No payment gateway.** Tenants pay to the PG's own UPI ID (`upi://pay` deep link with the amount filled in). Staff *Mark paid*, or confirm the tenant's *I've paid* claim.
- **WhatsApp without a paid API.** The backend returns ready `wa.me` click-to-chat links with the message in the tenant's language, signed "Team <PG name>". Staff tap to send from the PG's WhatsApp. Swapping in the WhatsApp Business Cloud API later only touches `messaging/Messages`.
- **Money paths are race-safe.** Every payment locks the invoice row; receipt numbers come from a per-org, per-financial-year counter row updated in the same transaction, so they are unique, gapless and never reused. One live tenant per bed is enforced by a partial unique index.
- **Privacy.** Only the last 4 ID characters are stored, AES-256-GCM encrypted (`APP_ID_ENCRYPTION_KEY`); never logged. Photos are type-checked by magic bytes and stored under random names.
- **Roles.** Owner (everything), Manager (assigned PGs, can invite caretakers/cooks), Caretaker (rent, beds, tenants, food, expenses for their PG), Cook (food only). Role/property changes and deactivation take effect within 30 s.
- **Audit.** Every change writes to `audit_log` in the same transaction; a database trigger rejects UPDATE/DELETE/TRUNCATE.
- **PIN hashing** (BCrypt) runs on a small platform-thread pool outside DB transactions — see the stress report for why.

## Tests

- `tests/api_test.py` — 139 black-box checks across all modules, including role/tenant isolation and security cases. `BASE_URL=http://localhost:8080 python3 tests/api_test.py`
- `stress/` — step-wise k6 load test per module, race-condition tests, and the seed for 1,000 PGs. See `stress/REPORT.md`.
- CI: `.github/workflows/ci.yml` builds, starts the API against Postgres and runs the API suite.

## Operations

- Profiles: `prod` (VM/Docker: actuator on private port 8081, ECS JSON logs), `gcp` (Cloud Run: health only, Cloud Logging JSON).
- Health: `:8081/actuator/health/readiness` (prod) or `/actuator/health/readiness` (gcp), metrics: `:8081/actuator/prometheus` (prod).
- Forgotten PINs: owners/managers reset staff with `POST /api/staff/{id}/reset-pin`; support resets an owner via `POST /internal/admin/owner-pin-reset` (needs `APP_ADMIN_TOKEN`).
- Backups: the `backup` service dumps nightly at 02:30 IST, keeps 14 days. Test a restore before go-live.
- Invoices for the month are generated nightly at 00:05 IST (idempotent, safe with several instances).
- Festival dates are platform data in Flyway migrations: add next year's movable festivals (Diwali, Sankranti…) in a new migration each year.
