#!/usr/bin/env python3
"""
Concurrency / race-condition tests for the money and bed paths.

Fires many simultaneous requests at the *same* record (released together by a
barrier) and checks that exactly the right number succeed, then verifies
database invariants (no double payments, gapless receipt numbers, one live
tenant per bed).

    pip install requests psycopg2-binary   (psycopg2 optional; falls back to psql)
    BASE_URL=http://localhost:8080 DB="host=localhost dbname=pgcontrol_load user=pgcontrol" \
        python3 stress/concurrency_test.py
"""
import os
import random
import subprocess
import sys
import threading
from concurrent.futures import ThreadPoolExecutor

import requests

BASE = os.environ.get("BASE_URL", "http://localhost:8080")
DB = os.environ.get("DB", "host=localhost dbname=pgcontrol_load user=pgcontrol")
RESULTS = []


def sql(q):
    out = subprocess.run(["psql", DB, "-AtXc", q], capture_output=True, text=True, check=True).stdout.strip()
    return out


def check(name, cond, detail=""):
    RESULTS.append((name, bool(cond)))
    print(f"  [{'PASS' if cond else 'FAIL'}] {name}" + (f"  -> {detail}" if detail else ""))


def burst(n, fn):
    """Run fn(i) in n threads released at the same instant; return list of results."""
    barrier = threading.Barrier(n)

    def run(i):
        barrier.wait()
        return fn(i)

    with ThreadPoolExecutor(max_workers=n) as ex:
        return list(ex.map(run, range(n)))


def mobile():
    return "9" + "".join(random.choice("0123456789") for _ in range(9))


def main():
    s = requests.Session()
    adapter = requests.adapters.HTTPAdapter(pool_connections=100, pool_maxsize=100)
    s.mount("http://", adapter)
    reg = s.post(BASE + "/api/auth/register", json={"pgName": "Race PG", "ownerName": "R", "mobile": mobile(), "pin": "4826"}).json()
    tok = reg["token"]
    org = reg["orgId"]
    H = {"Authorization": "Bearer " + tok}
    p = s.post(BASE + "/api/properties", json={"name": "Race House"}, headers=H).json()["id"]
    beds = s.post(BASE + f"/api/properties/{p}/rooms", headers=H, json={"name": "1", "beds": [
        {"label": c, "monthlyRent": 10000} for c in "ABCDE"]}).json()["bedIds"]

    print("\n== Race 1: 40 staff tap 'Mark paid' (full amount) on the same invoice ==")
    t = s.post(BASE + "/api/tenants", headers=H, json={"bedId": beds[0], "name": "Race One", "phone": mobile()}).json()
    inv = s.get(BASE + f"/api/invoices?propertyId={p}", headers=H).json()["items"][0]["id"]
    codes = burst(40, lambda i: s.post(BASE + f"/api/invoices/{inv}/mark-paid", headers=H, json={"method": "CASH"}).status_code)
    check("exactly one success", codes.count(200) == 1, f"200x{codes.count(200)}, 409x{codes.count(409)}, other={[c for c in codes if c not in (200, 409)]}")
    check("one confirmed payment in DB", sql(f"select count(*) from payments where invoice_id={inv} and status='CONFIRMED'") == "1")
    check("paid_amount == amount", sql(f"select paid_amount = amount from invoices where id={inv}") == "t")

    print("\n== Race 2: 60 concurrent ₹10 partial payments on one invoice ==")
    t2 = s.post(BASE + "/api/tenants", headers=H, json={"bedId": beds[1], "name": "Race Two", "phone": mobile()}).json()
    inv2 = [i for i in s.get(BASE + f"/api/invoices?propertyId={p}", headers=H).json()["items"] if i["tenantId"] == t2["id"]][0]["id"]
    codes = burst(60, lambda i: s.post(BASE + f"/api/invoices/{inv2}/mark-paid", headers=H, json={"amount": 10, "method": "UPI"}).status_code)
    okc = codes.count(200)
    paid = sql(f"select paid_amount from invoices where id={inv2}")
    check("all 60 accepted (serialised, none lost)", okc == 60, f"200x{okc} other={set(codes)}")
    check("paid_amount = 10 x successes", float(paid) == 10 * okc, f"paid={paid}")
    check("payment rows = successes", sql(f"select count(*) from payments where invoice_id={inv2}") == str(okc))

    print("\n== Race 3: 30 people try to fill the same empty bed ==")
    codes = burst(30, lambda i: s.post(BASE + "/api/tenants", headers=H, json={"bedId": beds[2], "name": f"Bed Racer {i}", "phone": mobile()}).status_code)
    check("exactly one tenant created", codes.count(201) == 1, f"201x{codes.count(201)} 409x{codes.count(409)} other={[c for c in codes if c not in (201, 409)]}")
    check("one live tenant on bed", sql(f"select count(*) from tenants where bed_id={beds[2]} and status in ('ACTIVE','NOTICE')") == "1")

    print("\n== Race 4: tenant claims, 20 staff confirm at once ==")
    t4 = s.post(BASE + "/api/tenants", headers=H, json={"bedId": beds[3], "name": "Race Four", "phone": mobile()}).json()
    link = s.post(BASE + f"/api/tenants/{t4['id']}/app-link", headers=H).json()["link"].rsplit("/", 1)[1]
    ttok = s.post(BASE + "/api/auth/tenant", json={"token": link}).json()["token"]
    tinv = s.get(BASE + "/api/tenant-app/invoices", headers={"Authorization": "Bearer " + ttok}).json()[0]["id"]
    # tenant double-taps "I've paid" 10 times at once
    claims = burst(10, lambda i: s.post(BASE + f"/api/tenant-app/invoices/{tinv}/claim", headers={"Authorization": "Bearer " + ttok}).status_code)
    check("double-tap claim -> one open claim", claims.count(200) == 1, f"{claims}")
    pay = sql(f"select id from payments where invoice_id={tinv} and status='CLAIMED'")
    codes = burst(20, lambda i: s.post(BASE + f"/api/payments/{pay}/confirm", headers=H).status_code)
    check("exactly one confirm succeeds", codes.count(200) == 1, f"200x{codes.count(200)} 409x{codes.count(409)}")
    check("one receipt for the payment", sql(f"select count(*) from receipts where payment_id={pay}") == "1")

    print("\n== Race 5: confirm vs reject at the same moment ==")
    t5 = s.post(BASE + "/api/tenants", headers=H, json={"bedId": beds[4], "name": "Race Five", "phone": mobile()}).json()
    link = s.post(BASE + f"/api/tenants/{t5['id']}/app-link", headers=H).json()["link"].rsplit("/", 1)[1]
    ttok5 = s.post(BASE + "/api/auth/tenant", json={"token": link}).json()["token"]
    inv5 = s.get(BASE + "/api/tenant-app/invoices", headers={"Authorization": "Bearer " + ttok5}).json()[0]["id"]
    pay5 = s.post(BASE + f"/api/tenant-app/invoices/{inv5}/claim", headers={"Authorization": "Bearer " + ttok5}).json()["paymentId"]
    codes = burst(20, lambda i: s.post(BASE + f"/api/payments/{pay5}/{'confirm' if i % 2 else 'reject'}", headers=H).status_code)
    status = sql(f"select status from payments where id={pay5}")
    inv_status = sql(f"select status from invoices where id={inv5}")
    check("only one of confirm/reject wins", codes.count(200) == 1, f"{sorted(codes)}")
    check("invoice state matches payment", (status, inv_status) in [("CONFIRMED", "PAID"), ("REJECTED", "UNPAID")], f"{status}/{inv_status}")

    print("\n== Race 6: 50 receipts issued concurrently across one org ==")
    unpaid = [i["id"] for i in s.get(BASE + f"/api/invoices?propertyId={p}&status=PARTIAL", headers=H).json()["items"]]
    target = unpaid[0] if unpaid else inv2
    burst(50, lambda i: s.post(BASE + f"/api/invoices/{target}/mark-paid", headers=H, json={"amount": 1}).status_code)
    gaps = sql(f"""select count(*) from (select fy, seq, lag(seq) over (partition by fy order by seq) prev from receipts where org_id={org}) x
                   where prev is not null and seq <> prev + 1""")
    dup = sql(f"select count(*) - count(distinct receipt_no) from receipts where org_id={org}")
    seqmax = sql(f"select coalesce(max(seq),0) = (select last_value from receipt_sequences where org_id={org} limit 1) from receipts where org_id={org}")
    check("receipt numbers gapless", gaps == "0", f"gaps={gaps}")
    check("receipt numbers unique", dup == "0")
    check("counter == highest receipt number", seqmax == "t")

    print("\n== Global invariants (whole database, after all stress runs) ==")
    bad_paid = sql("""select count(*) from invoices i where paid_amount <> coalesce((select sum(amount) from payments p
                      where p.invoice_id = i.id and p.status = 'CONFIRMED'), 0)""")
    check("every invoice paid_amount = sum of confirmed payments", bad_paid == "0", f"mismatches={bad_paid}")
    check("no invoice overpaid", sql("select count(*) from invoices where paid_amount > amount") == "0")
    check("every confirmed payment has exactly one receipt",
          sql("select count(*) from payments p where status='CONFIRMED' and (select count(*) from receipts r where r.payment_id = p.id) <> 1") == "0")
    check("no receipt for an unconfirmed payment", sql("select count(*) from receipts r join payments p on p.id = r.payment_id where p.status <> 'CONFIRMED'") == "0")
    gaps_all = sql("""select count(*) from (select org_id, fy, seq, lag(seq) over (partition by org_id, fy order by seq) prev from receipts) x
                      where prev is not null and seq <> prev + 1""")
    check("receipt numbering gapless in every org/FY", gaps_all == "0", f"gaps={gaps_all}")
    check("receipt counters match", sql("""select count(*) from receipt_sequences s where last_value <> (select max(seq) from receipts r
                                           where r.org_id = s.org_id and r.fy = s.fy)""") == "0")
    check("max one live tenant per bed", sql("select count(*) from (select bed_id from tenants where status in ('ACTIVE','NOTICE') and bed_id is not null group by bed_id having count(*) > 1) x") == "0")
    check("max one open claim per invoice", sql("select count(*) from (select invoice_id from payments where status='CLAIMED' group by invoice_id having count(*) > 1) x") == "0")
    check("PAID invoices are fully paid", sql("select count(*) from invoices where status='PAID' and paid_amount < amount") == "0")
    check("audit log still append-only", "append-only" in subprocess.run(["psql", DB, "-AtXc", "delete from audit_log where id = (select min(id) from audit_log)"],
                                                                         capture_output=True, text=True).stderr)

    passed = sum(1 for _, ok in RESULTS if ok)
    print(f"\n{passed}/{len(RESULTS)} concurrency checks passed")
    return 0 if passed == len(RESULTS) else 1


if __name__ == "__main__":
    sys.exit(main())
