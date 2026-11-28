# PG Control — readiness & stress test report

Date: 28 Nov 2026 · Build: Spring Boot 4.1.2, Java 21, Jetty 12.1, Hibernate 7.4, PostgreSQL 16.15

## Verdict

**Ready for a production pilot**, with the deployment checklist at the end completed. All 15 modules from the client demo guide are implemented, pass 129 functional checks and 26 race-condition/data-integrity checks, and held **~990 requests/second at p95 67 ms with zero server errors** on a deliberately small machine (2 vCPU, 7 GB, with the app, PostgreSQL and the load generator all on the same box). Stress testing found 4 real defects; all are fixed and re-tested.

## Test setup

| | |
|---|---|
| Machine | 2 vCPU, 7 GB RAM; app (1 GB heap, 20 DB connections), Postgres and k6 share it, so numbers are a floor |
| Data | 1,000 PG organisations, 2,000 properties, 60,000 beds, 50,877 tenants, 305,000 invoices, 283,000 payments/receipts, 48,000 expenses (`stress/sql/seed.sql`) |
| Method | k6, one module at a time, stepping 10 → 25 → 50 → 100 virtual users, 30 s per step, 0.1 s think time (each VU is far busier than a real user) |
| Extra runs | breakpoint (150/200/300 VUs), 5-minute soak at 100 VUs, concurrency races, whole-database invariants |

## Results by module (round 2, after fixes)

| Module | 10 VU rps / p95 | 25 VU rps / p95 | 50 VU rps / p95 | 100 VU rps / p95 / p99 | HTTP errors | Checks |
|---|---|---|---|---|---|---|
| Auth (PIN login, tenant link) | 47 / 394 ms | 48 / 1104 ms | 53 / 2234 ms | 59 / 4137 / 4216 ms | 0.00% | 100% |
| Beds board | 182 / 9 ms | 445 / 12 ms | 829 / 22 ms | 1304 / 66 / 116 ms | 0.00% | 100% |
| Tenants (list, search, add/move-out) | 111 / 10 ms | 270 / 10 ms | 518 / 19 ms | 911 / 54 / 106 ms | 0.00% | 100% |
| Rent (mark paid, lists, reminders) | 94 / 14 ms | 232 / 17 ms | 433 / 33 ms | 676 / 104 / 179 ms | 0.00% | 100% |
| Receipts & HRA | 269 / 7 ms | 662 / 9 ms | 1147 / 27 ms | 1496 / 89 / 174 ms | 0.00% | 100% |
| Food (plates, menu, skips, cost) | 102 / 8 ms | 255 / 8 ms | 492 / 12 ms | 905 / 35 / 62 ms | 1.37%* | 100% |
| Expenses | 96 / 8 ms | 236 / 9 ms | 459 / 11 ms | 843 / 34 / 57 ms | 0.00% | 100% |
| Requests (raise → start → done) | 200 / 6 ms | 487 / 10 ms | 868 / 24 ms | 1048 / 137 / 265 ms | 0.00% | 100% |
| Dashboard & insights | 96 / 6 ms | 238 / 7 ms | 454 / 14 ms | 838 / 41 / 92 ms | 0.00% | 100% |
| Tenant app | 130 / 5 ms | 322 / 5 ms | 620 / 10 ms | 1108 / 26 / 58 ms | 0.00% | 100% |
| **Realistic mix** | 132 / 6 ms | 326 / 8 ms | 620 / 15 ms | **992 / 67 / 122 ms** | 0.13%* | 100% |

\* Expected business rejections, not failures: tenants on a no-meals plan or past the meal cut-off get `400`, which k6 counts as a failed HTTP request. Every check passed.

**Auth is intentionally slow per request**: PINs are BCrypt-hashed (cost 10), which caps logins at ~50–60/second on 2 cores. Latency above is queueing from 100 VUs logging in nonstop (6,000 logins/minute). Real staff log in once per 12-hour token, so this ceiling is ~200,000 logins/hour.

**Soak (5 min, 100 VUs, mixed):** 260,873 requests, 870 rps, p95 101 ms, p99 174 ms, zero server errors. Heap old-gen settled at 128 MB of 1 GB, longest GC pause 21 ms, no DB pool waits at the end.

**Breakpoint:** throughput plateaus at ~860 rps on this box (CPU-bound). Past ~150 simultaneous *logins* the app sheds load with a fast `503 BUSY` on login only; no other endpoint errored and there were no `500`s at any level.

## Defects found by stress testing (all fixed)

| # | Found in | Symptom | Root cause | Fix | Before → after |
|---|---|---|---|---|---|
| 1 | Auth | 9–11% errors, p99 26 s, DB pool timeouts across the whole app | BCrypt ran on virtual threads (not pre-empted, so 2 hashes froze both CPU carriers) and inside a DB transaction (held a connection per hash) | `PinHasher`: fixed platform-thread pool sized to cores, bounded queue with fast `503`, hashing outside transactions; lockout counter became one atomic `UPDATE` | errors 11% → 0%, no pool timeouts |
| 2 | Requests | 46% errors | Tenant app request endpoint accepted only multipart; a request without a photo (plain form) got `415` | Accept multipart and form posts | 46% → 0% |
| 3 | Requests, dashboard | Slowest queries: requests count 5 ms mean / 230 ms max, dashboard counters 8.3 ms | No index led with `property_id`; `(:x IS NULL OR col = :x)` filter defeated the index | Migration `V3__performance_indexes.sql` + dynamic filter | 5.0 ms → 0.6 ms; 8.3 ms → 1.0 ms |
| 4 | Insights | p95 339 ms, plateau at 349 rps at 100 VUs | ~12 aggregate queries per call | 60-second cache per org + property scope (month-level trends) | 349 → 838 rps, p95 339 → 41 ms |

Also fixed while getting the build to run: text-block SQL losing a trailing space (`ANDt.status`), audit writes inside read-only transactions (police register), stale JDBC read after a JPA save (notice/move-out), duplicate registration of the JWT filter, Jackson 3 config key, nested JPA repositories not scanned. Raw logs: `results/round1_before_fixes.log`, `results/round2_after_fixes.log`.

## Correctness under concurrency (`stress/concurrency_test.py`) — 26/26 pass

- 40 staff tap *Mark paid* on one invoice at once → exactly 1 succeeds, 1 payment row.
- 60 simultaneous ₹10 partial payments on one invoice → all 60 recorded, paid amount exactly ₹600.
- 30 people fill the same bed at once → exactly 1 tenant (database-enforced).
- Tenant double-taps *I've paid* 10× → one open claim; 20 staff confirm at once → 1 confirm, 1 receipt.
- Confirm and reject racing → exactly one wins, invoice state consistent.
- 50 receipts issued concurrently in one org → numbers unique and gapless.
- After every run, across the whole database: every invoice's paid amount equals its confirmed payments; no overpayment; every confirmed payment has exactly one receipt; receipt numbers gapless per org per financial year; one live tenant per bed; audit log rejects deletes.

## Functional coverage (`tests/api_test.py`) — 129/129 pass

Auth & lockout (10), settings & add-ons (8), beds (5), tenants incl. prorating and search (10), Excel import/export (5), rent & receipts (17), tenant app (13), HRA (3), staff roles & property scope (14), ID register (5), food (6), expenses (4), requests incl. fake-image rejection (9), wishes (4), dashboard & insights (7), audit (3), cross-organisation isolation (6).

## Capacity estimate

A realistic peak (rent week, mornings): 1,000 PGs × ~52 users, 10% active at once, one request every 15 s ≈ **350 requests/second**. The 2-vCPU all-in-one box sustained ~990 rps at p95 67 ms, so roughly **2.5–3× headroom**. Recommended production start: app on 2 vCPU / 2 GB, managed PostgreSQL 2 vCPU / 4 GB, separately. Scale out by adding app instances behind nginx (stateless; invoice job uses a Postgres advisory lock); move the login rate limiter to nginx (already in `deploy/nginx.conf`).

## Deployment checklist

- [ ] Run `mvn package` once on your build machine/CI (this sandbox had no Maven Central access; the code was compiled and run against the identical Spring Boot 4.1.2 jar set, but the Maven build itself was not executed here).
- [ ] Generate secrets in `.env` (`openssl rand -base64 48` / `32`). **Back up `APP_ID_ENCRYPTION_KEY`** — losing it makes stored ID digits unreadable.
- [ ] TLS via `deploy/nginx.conf`; set `APP_PUBLIC_BASE_URL` and `APP_CORS_ORIGINS` to the real domain.
- [ ] Keep port 8081 private; scrape `/actuator/prometheus`; alert on 5xx rate, p95 > 500 ms, Hikari pending > 0, disk.
- [ ] Test a backup restore (`deploy/backup.sh` header) before go-live.
- [ ] Add next year's movable festival dates in a migration.
- [ ] Run `tests/api_test.py` against staging, then `stress/run_all.sh` on the production-sized environment.

## Known limits / next steps

- No web or mobile front end in this deliverable — this is the API the app screens call.
- WhatsApp is click-to-chat links (no paid API, matching the guide). Fully automatic sending needs the WhatsApp Business Cloud API.
- Invoices/receipts/register are printable HTML; add server-side PDF if owners want attachments.
- Rate limiting in the app is per instance; use nginx limits when running more than one instance.
- On-premise "works without internet" mode is the same Docker Compose stack on an office PC; data sync between an office PC and the cloud is not built.
