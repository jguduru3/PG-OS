# Architecture

## System

```
 Phones (owner, manager, caretaker, cook, tenants)
        │ HTTPS
        ▼
 ┌──────────────────────┐   /api, /internal   ┌──────────────────────────┐     ┌──────────────┐
 │ frontend (nginx)     │ ──────────────────▶ │ backend (Spring Boot)    │ ──▶ │ PostgreSQL 16│
 │ React PWA, static    │   or LB path rules  │ stateless, JWT           │     └──────────────┘
 │ /config.js at start  │                     │ /data volume for photos  │
 └──────────────────────┘                     └──────────────────────────┘
```

The two apps share nothing at build time. The only contract is the HTTP API ([BACKEND-API.md](BACKEND-API.md)). The web container learns the API address at start-up (`API_URL` env → `/config.js`), so one web image works locally, on run.app URLs and behind a domain.

## Backend — `backend/src/main/java/in/truerenewables/pgcontrol/…`

Package per module; inside each, the same layers: `*Controller` (HTTP, validation, role checks) → `*Service` (transactions, rules) → repositories / JDBC queries → entities.

| Package | Demo-guide module |
|---|---|
| `rent`, `receipt` | 1 Rent & UPI claims, 2 Receipts / HRA |
| `property` | 3 Floors, rooms, beds; 13 Multi-property |
| `tenant`, `idcheck` | 4 Tenants & import, 5 Police / ID register |
| `food` | 6 Menu, dinner skips, plate counts |
| `expense` | 7 Expenses |
| `request` | 8 Requests with photos |
| `wish` | 9 Birthday / anniversary wishes |
| `staff`, `security` | 10 Staff, roles, PIN + JWT login |
| `insight`, `dashboard` | 11 Insights, home summary |
| `org` | 12 Branding, language, add-ons |
| `tenantapp` | 14 Tenant app (magic link) |
| `offer` | 15 Offers |
| `audit`, `messaging`, `ops`, `config`, `common` | Append-only activity log, WhatsApp/UPI links, internal jobs, config, errors |

Data-integrity rules live in the database, not only in code: one live tenant per bed (partial unique index), gapless receipt numbers per org and financial year, row locks when confirming a payment, append-only audit (trigger). Schema changes are Flyway migrations (`db/migration`).

## Frontend — `frontend/src`

```
core/        no UI: api/http.ts + types.ts, auth/session.ts, i18n (en, te, hi), format, property store, config
shared/ui/   design system: styles.css (glass), components.tsx, icons.tsx, charts.tsx
features/    one folder per module: <Page>.tsx + api.ts (TanStack Query hooks)
layouts/     StaffLayout (frosted tab bar + quick-action FAB, tabs by role)
tenant/      tenant app (Home, Rent, Food, Help, Profile)
app/         router
```

Features import from `core` and `shared`. Where flows cross (a tenant's page marking rent paid, a bed opening the add-tenant sheet) a feature reuses another feature's `api.ts` or sheet directly; nothing in `core` or `shared` imports from `features`.

### Mapping to the demo layout

| Demo screen | Route | Notes |
|---|---|---|
| Home: greeting, collection hero, "needs you" cards, services grid | `/` | Same card order as the demo; live numbers from `/api/invoices/summary` |
| Rent: not paid / paid, mark paid, notify, confirm UPI claim | `/rent` | Overdue + pending-claim count is the tab badge |
| Beds: floors, room cards, bed chips | `/beds` | Tap a free bed → add tenant |
| Insights: KPIs, trend, expenses donut, dues aging | `/insights` | `/api/insights/series` |
| Profile hub: branding, payments, language, add-ons, properties, staff, activity, police register, offers | `/profile`, `/settings/*` | |
| Tenant app | `/t/:token` → `/me/*` | Rent hero with UPI pay, today's menu with dinner switch, help requests |

Tabs by role: owner/manager → Home, Rent, Beds, Insights, Profile; caretaker → Tenants instead of Insights; cook → Food, Profile.

### Glass design system

Mesh-gradient background, frosted surfaces (`backdrop-filter: blur + saturate`, translucent fill, 1px light border, soft shadow), gradient hero cards, floating frosted tab bar. Tokens are CSS variables at the top of `styles.css`, with a dark variant (`prefers-color-scheme`) and a solid fallback for `prefers-reduced-transparency` and browsers without `backdrop-filter`. Icons are solid (Phosphor Icons fill weight, MIT; bold weight for small navigation glyphs), inlined as SVG paths generated into `shared/ui/icon-paths.ts` by `frontend/scripts/gen-icons.mjs` — change the mapping there and re-run to swap an icon. Fonts are bundled (Noto Sans Latin, Telugu, Devanagari), so the app works offline.
