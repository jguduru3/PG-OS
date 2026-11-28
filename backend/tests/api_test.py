#!/usr/bin/env python3
"""
PG Control - black-box integration tests, one section per module.

Runs against a live backend + PostgreSQL:
    pip install requests openpyxl
    BASE_URL=http://localhost:8080 python3 tests/api_test.py

Every run registers a fresh organisation (random mobile numbers), so it is safe
to run repeatedly against the same database. Exit code 0 = all checks passed.
"""
import datetime as dt
import io
import os
import random
import sys
import time

import requests

BASE = os.environ.get("BASE_URL", "http://localhost:8080")
S = requests.Session()
RESULTS = []
TODAY = dt.date.today()


def mobile():
    return str(random.choice([6, 7, 8, 9])) + "".join(random.choice("0123456789") for _ in range(9))


def check(module, name, cond, detail=""):
    RESULTS.append((module, name, bool(cond), detail))
    mark = "PASS" if cond else "FAIL"
    print(f"  [{mark}] {name}" + (f"  -> {detail}" if not cond and detail else ""))
    return cond


def call(method, path, token=None, expect=None, **kw):
    headers = kw.pop("headers", {})
    if token:
        headers["Authorization"] = "Bearer " + token
    r = S.request(method, BASE + path, headers=headers, timeout=30, **kw)
    if expect is not None and r.status_code != expect:
        print(f"    ! {method} {path} -> {r.status_code} (expected {expect}): {r.text[:300]}")
    return r


def section(title):
    print(f"\n== {title} ==")


def main():
    # ---------------------------------------------------------------- AUTH
    section("1. Auth & onboarding")
    owner_mobile = mobile()
    r = call("POST", "/api/auth/register", json={"pgName": "Sri Rama PG", "ownerName": "Rama Rao", "mobile": owner_mobile,
                                                  "pin": "4826", "language": "te"}, expect=201)
    check("auth", "owner registers", r.status_code == 201)
    owner = r.json()["token"]
    check("auth", "weak PIN rejected", call("POST", "/api/auth/register", json={"pgName": "X", "ownerName": "Y", "mobile": mobile(), "pin": "1111"}).status_code == 400)
    check("auth", "duplicate mobile rejected", call("POST", "/api/auth/register", json={"pgName": "X", "ownerName": "Y", "mobile": owner_mobile, "pin": "4826"}).status_code == 409)
    check("auth", "bad phone rejected", call("POST", "/api/auth/register", json={"pgName": "X", "ownerName": "Y", "mobile": "12345", "pin": "4826"}).status_code == 400)
    r = call("POST", "/api/auth/login", json={"mobile": "+91 " + owner_mobile, "pin": "4826"})
    check("auth", "login with +91 prefix", r.status_code == 200 and r.json().get("role") == "OWNER", r.text[:200])
    check("auth", "wrong PIN = 401", call("POST", "/api/auth/login", json={"mobile": owner_mobile, "pin": "9999"}).status_code == 401)
    check("auth", "no token = 401", call("GET", "/api/properties").status_code == 401)
    check("auth", "garbage token = 401", call("GET", "/api/properties", token="abc.def.ghi").status_code == 401)
    r = call("GET", "/api/properties", token=owner)
    check("auth", "401 body is problem+json with code", call("GET", "/api/dashboard").json().get("code") == "UNAUTHENTICATED")

    # lockout on a throwaway account
    lock_mobile = mobile()
    call("POST", "/api/auth/register", json={"pgName": "Lock PG", "ownerName": "L", "mobile": lock_mobile, "pin": "4826"})
    codes = [call("POST", "/api/auth/login", json={"mobile": lock_mobile, "pin": "0000"}).status_code for _ in range(5)]
    r = call("POST", "/api/auth/login", json={"mobile": lock_mobile, "pin": "4826"})
    check("auth", "account locks after 5 wrong PINs", r.status_code == 423, f"{codes} then {r.status_code}")

    # ---------------------------------------------------------------- SETTINGS / BRAND
    section("2. Settings, brand, language, add-ons")
    r = call("PUT", "/api/settings", token=owner, json={"brandName": "Sri Rama PG", "brandColor": "#0E7C66", "upiId": "sriramapg@okhdfc",
                                                         "whatsappNumber": "9876500000", "landlordName": "Rama Rao", "landlordPan": "ABCDE1234F",
                                                         "logoUrl": "https://example.com/logo.png"})
    check("settings", "update brand/UPI/PAN", r.status_code == 200 and r.json()["upiId"] == "sriramapg@okhdfc", r.text[:200])
    check("settings", "invalid PAN rejected", call("PUT", "/api/settings", token=owner, json={"landlordPan": "123"}).status_code == 400)
    check("settings", "invalid colour rejected", call("PUT", "/api/settings", token=owner, json={"brandColor": "red;}"}).status_code == 400)
    check("settings", "non-https logo rejected", call("PUT", "/api/settings", token=owner, json={"logoUrl": "javascript:alert(1)"}).status_code == 400)
    feats = call("GET", "/api/settings", token=owner).json()["features"]
    check("settings", "default add-ons", feats["FOOD"] and feats["WISHES"] and not feats["GST_INVOICING"], str(feats))

    # ---------------------------------------------------------------- PROPERTIES / BEDS
    section("3. Properties, rooms, beds")
    r = call("POST", "/api/properties", token=owner, json={"name": "Sri Rama PG - Madhapur", "address": "Plot 12, Madhapur, Hyderabad"}, expect=201)
    p1 = r.json()["id"]
    r = call("POST", f"/api/properties/{p1}/rooms", token=owner, json={"name": "101", "floor": "1", "beds": [
        {"label": "A", "monthlyRent": 8500}, {"label": "B", "monthlyRent": 8500}, {"label": "C", "monthlyRent": 7500}]}, expect=201)
    beds101 = r.json()["bedIds"]
    r = call("POST", f"/api/properties/{p1}/rooms", token=owner, json={"name": "102", "floor": "1", "beds": [
        {"label": "A", "monthlyRent": 12000}, {"label": "B", "monthlyRent": 12000}]}, expect=201)
    beds102 = r.json()["bedIds"]
    check("beds", "rooms + beds created", len(beds101) == 3 and len(beds102) == 2)
    check("beds", "duplicate room rejected", call("POST", f"/api/properties/{p1}/rooms", token=owner, json={"name": "101"}).status_code == 409)
    check("beds", "negative rent rejected", call("POST", f"/api/properties/{p1}/rooms", token=owner,
                                                  json={"name": "103", "beds": [{"label": "A", "monthlyRent": -1}]}).status_code == 400)
    r = call("POST", "/api/properties", token=owner, json={"name": "Sri Rama PG - Kondapur", "gstNumber": "36ABCDE1234F1Z5"})
    check("addons", "GST number blocked while GST add-on off", r.status_code == 403 and r.json().get("code") == "FEATURE_DISABLED")
    r = call("POST", "/api/properties", token=owner, json={"name": "Sri Rama PG - Kondapur"}, expect=201)
    p2 = r.json()["id"]
    call("POST", f"/api/properties/{p2}/rooms", token=owner, json={"name": "G1", "beds": [{"label": "A", "monthlyRent": 9000}]})
    board = call("GET", f"/api/properties/{p1}/beds", token=owner).json()
    check("beds", "board shows 5 empty beds", board["total"] == 5 and board["empty"] == 5, str(board)[:200])

    # ---------------------------------------------------------------- TENANTS
    section("4. Tenants (fill bed, prorate, notice, search, app link)")
    move_in = TODAY.replace(day=min(TODAY.day, 28))
    r = call("POST", "/api/tenants", token=owner, json={"bedId": beds101[0], "name": "Ravi Kumar", "phone": "9876543210", "language": "te",
                                                         "dateOfBirth": TODAY.replace(year=2000).isoformat(), "moveInDate": TODAY.replace(day=1).isoformat(),
                                                         "depositAmount": 10000}, expect=201)
    ravi = r.json()
    check("tenants", "tenant added, rent from bed", ravi["monthlyRent"] == 8500 and ravi["rentStatus"] == "UNPAID", str(ravi)[:200])
    r = call("POST", "/api/tenants", token=owner, json={"bedId": beds101[0], "name": "Double Booker", "phone": "9876543211"})
    check("tenants", "occupied bed rejected (DB-enforced)", r.status_code == 409 and r.json().get("code") == "BED_OCCUPIED", r.text[:200])

    # prorated: move in on the 16th of a 30-day month -> 15/30
    import calendar
    days = calendar.monthrange(TODAY.year, TODAY.month)[1]
    mid = TODAY.replace(day=16)
    r = call("POST", "/api/tenants", token=owner, json={"bedId": beds101[1], "name": "Anita Sharma", "phone": "9123456780", "language": "hi",
                                                         "moveInDate": mid.isoformat()}, expect=201)
    anita = r.json()
    expected = round(8500 * (days - 16 + 1) / days)
    check("tenants", f"first month prorated ({expected})", float(anita["currentDue"]) == expected, f"due={anita['currentDue']}")

    others = []
    for i, bed in enumerate([beds101[2], beds102[0], beds102[1]]):
        r = call("POST", "/api/tenants", token=owner, json={"bedId": bed, "name": f"Tenant {i}", "phone": mobile(), "language": "en",
                                                             "moveInDate": TODAY.replace(day=1).isoformat()}, expect=201)
        others.append(r.json())
    r = call("GET", f"/api/tenants/search?q=ravi", token=owner)
    check("tenants", "search by name", r.status_code == 200 and any(t["name"] == "Ravi Kumar" for t in r.json()))
    check("tenants", "search by phone digits", any(t["id"] == ravi["id"] for t in call("GET", "/api/tenants/search?q=43210", token=owner).json()))
    check("tenants", "search by room", len(call("GET", "/api/tenants/search?q=102", token=owner).json()) == 2)
    lst = call("GET", f"/api/tenants?propertyId={p1}&filter=ID_PENDING", token=owner).json()
    check("tenants", "filter IDs to verify", lst["total"] == 5, str(lst["total"]))
    r = call("POST", f"/api/tenants/{others[2]['id']}/notice", token=owner, json={"moveOutDate": (TODAY + dt.timedelta(days=20)).isoformat()})
    check("tenants", "give notice", r.status_code == 200 and r.json()["status"] == "NOTICE")
    board = call("GET", f"/api/properties/{p1}/beds", token=owner).json()
    check("beds", "board: 4 occupied, 1 notice, 0 empty", (board["occupied"], board["onNotice"], board["empty"]) == (4, 1, 0), str(board)[:150])
    r = call("POST", f"/api/tenants/{ravi['id']}/app-link", token=owner)
    link = r.json()
    check("tenants", "app link + WhatsApp (Telugu)", link["link"].startswith(os.environ.get("PUBLIC_BASE_URL", "http")) and "/t/" in link["link"] and "wa.me/919876543210" in link["whatsapp"]["link"]
          and "నమస్కారం" in link["whatsapp"]["text"], str(link)[:200])
    ravi_token_link = link["link"].rsplit("/", 1)[1]

    # ---------------------------------------------------------------- EXCEL
    section("5. Excel import / export")
    import openpyxl
    call("POST", f"/api/properties/{p1}/rooms", token=owner, json={"name": "201", "beds": [{"label": "A", "monthlyRent": 9000}, {"label": "B", "monthlyRent": 9000}]})
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.append(["Name", "Phone", "Room", "Bed", "Monthly Rent", "Deposit", "Move-in Date", "Date of Birth", "Language"])
    ws.append(["Good Row", "9988776655", "201", "A", 9000, 5000, TODAY.replace(day=1).isoformat(), "1999-02-03", "hi"])
    ws.append(["", "12345", "999", "Z", "abc", "", "not-a-date", "", ""])
    ws.append(["Dup Bed", "9988776644", "201", "A", 9000, 0, "", "", ""])
    buf = io.BytesIO(); wb.save(buf)
    files = {"file": ("tenants.xlsx", buf.getvalue(), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")}
    r = call("POST", f"/api/tenants/import?propertyId={p1}&commit=true", token=owner, files=files)
    res = r.json()
    check("excel", "bad rows explained, nothing added", r.status_code == 200 and not res["committed"] and len(res["errors"]) >= 5, str(res)[:300])
    wb = openpyxl.Workbook(); ws = wb.active
    ws.append(["Name", "Phone", "Room", "Bed", "Monthly Rent"])
    ws.append(["Imported One", "9988776655", "201", "A", 9000])
    ws.append(["Imported Two", "9988776644", "201", "B", 9000])
    buf = io.BytesIO(); wb.save(buf)
    files = {"file": ("tenants.xlsx", buf.getvalue(), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")}
    r = call("POST", f"/api/tenants/import?propertyId={p1}&commit=false", token=owner, files=files)
    check("excel", "dry run validates only", r.json()["valid"] == 2 and not r.json()["committed"], r.text[:200])
    r = call("POST", f"/api/tenants/import?propertyId={p1}&commit=true", token=owner, files=files)
    check("excel", "clean sheet imported", r.json().get("added") == 2, r.text[:200])
    r = call("GET", "/api/tenants/export", token=owner)
    xl = openpyxl.load_workbook(io.BytesIO(r.content))
    check("excel", "export opens in Excel with all tenants", xl.active.max_row - 1 == 7, f"rows={xl.active.max_row - 1}")
    check("excel", "non-xlsx rejected", call("POST", f"/api/tenants/import?propertyId={p1}", token=owner,
                                              files={"file": ("x.csv", b"a,b", "text/csv")}).status_code == 400)

    # ---------------------------------------------------------------- RENT
    section("6. Rent: mark paid, claim/confirm, receipts, reminders")
    invs = call("GET", f"/api/invoices?propertyId={p1}", token=owner).json()
    check("rent", "invoices exist for this month", invs["total"] == 7, str(invs["total"]))
    ravi_inv = next(i for i in invs["items"] if i["tenantId"] == ravi["id"])
    r = call("POST", f"/api/invoices/{ravi_inv['id']}/mark-paid", token=owner, json={"amount": 99999, "method": "CASH"})
    check("rent", "overpayment rejected", r.status_code == 400 and r.json()["code"] == "OVERPAYMENT")
    r = call("POST", f"/api/invoices/{ravi_inv['id']}/mark-paid", token=owner, json={"amount": 5000, "method": "CASH"})
    pr = r.json()
    check("rent", "partial payment", r.status_code == 200 and pr["invoiceStatus"] == "PARTIAL" and float(pr["remaining"]) == 3500, r.text[:200])
    fy = pr["receipt"]["fy"]
    r = call("POST", f"/api/invoices/{ravi_inv['id']}/mark-paid", token=owner, json={"method": "UPI", "reference": "UTR123"})
    pr2 = r.json()
    check("rent", "remaining paid -> PAID", pr2["invoiceStatus"] == "PAID")
    check("receipts", "receipt numbers sequential", pr2["receipt"]["seq"] == pr["receipt"]["seq"] + 1 and pr2["receipt"]["receiptNo"].startswith(f"RCPT/{fy}/"))
    check("receipts", "receipt WhatsApp in Telugu", "రసీదు" in pr2["whatsapp"]["text"], pr2["whatsapp"]["text"])
    check("rent", "paying a PAID invoice = 409", call("POST", f"/api/invoices/{ravi_inv['id']}/mark-paid", token=owner).status_code == 409)
    html = call("GET", f"/api/receipts/{pr2['receipt']['id']}/html", token=owner).text
    check("receipts", "branded printable receipt", "#0E7C66" in html and pr2["receipt"]["receiptNo"] in html and "Ravi Kumar" in html)
    r = call("GET", f"/api/invoices/{next(i for i in invs['items'] if i['tenantId'] == anita['id'])['id']}/html", token=owner)
    check("rent", "invoice HTML has UPI deep link", "upi://pay?pa=sriramapg%40okhdfc" in r.text, r.text[:200])

    # tenant app: login via magic link, claim, staff confirm
    r = call("POST", "/api/auth/tenant", json={"token": ravi_token_link})
    check("tenant-app", "magic link login", r.status_code == 200 and r.json()["role"] == "TENANT")
    ravi_tok = r.json()["token"]
    link2 = call("POST", f"/api/tenants/{anita['id']}/app-link", token=owner).json()
    anita_tok = call("POST", "/api/auth/tenant", json={"token": link2["link"].rsplit("/", 1)[1]}).json()["token"]
    me = call("GET", "/api/tenant-app/me", token=anita_tok).json()
    check("tenant-app", "me shows due + brand", me["pgName"] == "Sri Rama PG" and float(me["due"]) == expected, str(me)[:200])
    my_invs = call("GET", "/api/tenant-app/invoices", token=anita_tok).json()
    check("tenant-app", "UPI link prefilled with amount", my_invs and f"am={expected:.2f}" in (my_invs[0]["upiLink"] or ""), str(my_invs)[:200])
    r = call("POST", f"/api/tenant-app/invoices/{my_invs[0]['id']}/claim", token=anita_tok, json={"reference": "UPI-REF-1"})
    check("tenant-app", "tenant says I've paid", r.status_code == 200 and r.json()["status"] == "PENDING_CONFIRMATION", r.text[:200])
    check("tenant-app", "double claim rejected", call("POST", f"/api/tenant-app/invoices/{my_invs[0]['id']}/claim", token=anita_tok).status_code == 409)
    check("tenant-app", "cannot claim someone else's invoice", call("POST", f"/api/tenant-app/invoices/{ravi_inv['id']}/claim", token=anita_tok).status_code == 404)
    check("tenant-app", "tenant cannot call staff API", call("GET", "/api/tenants", token=anita_tok).status_code == 403)
    check("tenant-app", "staff cannot call tenant API", call("GET", "/api/tenant-app/me", token=owner).status_code == 403)
    pend = call("GET", "/api/payments/pending", token=owner).json()
    check("rent", "pending confirmation listed", len(pend) == 1 and pend[0]["reference"] == "UPI-REF-1")
    r = call("POST", f"/api/invoices/{my_invs[0]['id']}/mark-paid", token=owner)
    check("rent", "mark-paid blocked while claim pending", r.status_code == 409 and r.json()["code"] == "CLAIM_PENDING")
    r = call("POST", f"/api/payments/{pend[0]['paymentId']}/confirm", token=owner)
    check("rent", "staff confirms -> PAID + receipt", r.status_code == 200 and r.json()["invoiceStatus"] == "PAID" and "रसीद" in r.json()["whatsapp"]["text"], r.text[:200])
    check("rent", "confirm twice = 409", call("POST", f"/api/payments/{pend[0]['paymentId']}/confirm", token=owner).status_code == 409)
    rec = call("GET", "/api/tenant-app/receipts", token=anita_tok).json()
    check("tenant-app", "tenant sees receipt", len(rec) == 1)
    check("tenant-app", "tenant can open own receipt", call("GET", f"/api/tenant-app/receipts/{rec[0]['id']}/html", token=anita_tok).status_code == 200)
    check("tenant-app", "tenant cannot open other's receipt", call("GET", f"/api/tenant-app/receipts/{pr2['receipt']['id']}/html", token=anita_tok).status_code == 404)

    # reject flow
    t0 = others[0]
    link3 = call("POST", f"/api/tenants/{t0['id']}/app-link", token=owner).json()
    t0_tok = call("POST", "/api/auth/tenant", json={"token": link3["link"].rsplit("/", 1)[1]}).json()["token"]
    inv0 = call("GET", "/api/tenant-app/invoices", token=t0_tok).json()[0]
    pay = call("POST", f"/api/tenant-app/invoices/{inv0['id']}/claim", token=t0_tok).json()
    r = call("POST", f"/api/payments/{pay['paymentId']}/reject", token=owner, json={"reason": "Not received"})
    inv0b = call("GET", "/api/tenant-app/invoices", token=t0_tok).json()[0]
    check("rent", "reject returns invoice to UNPAID", r.status_code == 200 and inv0b["status"] == "UNPAID", inv0b["status"])

    rem = call("GET", f"/api/invoices/{inv0['id']}/remind", token=owner).json()
    check("rent", "single reminder link", rem["link"].startswith("https://wa.me/91"), str(rem)[:200])
    allrem = call("GET", "/api/invoices/reminders", token=owner)
    check("rent", "remind-all returns list", allrem.status_code == 200 and isinstance(allrem.json(), list))
    r = call("POST", f"/api/invoices/generate?month={TODAY.strftime('%Y-%m')}", token=owner)
    check("rent", "generation idempotent (0 new)", r.json()["created"] == 0, r.text)

    # ---------------------------------------------------------------- HRA
    section("7. HRA receipts")
    h = call("GET", f"/api/tenants/{ravi['id']}/hra?fy={fy}", token=owner).json()
    check("hra", "HRA totals confirmed payments", float(h["total"]) == 8500 and h["landlordPan"] == "ABCDE1234F", str(h)[:200])
    check("hra", "bad FY rejected", call("GET", f"/api/tenants/{ravi['id']}/hra?fy=2026-99", token=owner).status_code == 400)
    check("hra", "tenant gets own HRA html", "HRA" in call("GET", f"/api/tenant-app/hra/html?fy={fy}", token=ravi_tok).text)

    # ---------------------------------------------------------------- STAFF & ROLES
    section("8. Staff, roles, property scope")
    r = call("POST", "/api/staff", token=owner, json={"name": "Suresh", "mobile": mobile(), "role": "CARETAKER", "propertyIds": [p2]}, expect=201)
    inv = r.json()
    check("staff", "invite returns link + WhatsApp", "/join?token=" in inv["inviteLink"] and inv["whatsapp"]["link"].startswith("https://wa.me/91"))
    token = inv["inviteLink"].split("token=")[1]
    r = call("POST", "/api/auth/accept-invite", json={"token": token, "pin": "5937"})
    care = r.json()["token"]
    check("staff", "caretaker sets PIN", r.status_code == 200 and r.json()["role"] == "CARETAKER")
    check("staff", "invite link single-use", call("POST", "/api/auth/accept-invite", json={"token": token, "pin": "5937"}).status_code == 400)
    check("staff", "caretaker sees only own property", [p["id"] for p in call("GET", "/api/properties", token=care).json()] == [p2])
    check("staff", "caretaker blocked from other property board", call("GET", f"/api/properties/{p1}/beds", token=care).status_code == 404)
    check("staff", "caretaker blocked from other tenant", call("GET", f"/api/tenants/{ravi['id']}", token=care).status_code == 404)
    check("staff", "caretaker cannot mark-paid other PG", call("POST", f"/api/invoices/{inv0['id']}/mark-paid", token=care).status_code == 404)
    check("staff", "caretaker cannot open insights", call("GET", "/api/insights", token=care).status_code == 403)
    check("staff", "caretaker cannot invite", call("POST", "/api/staff", token=care, json={"name": "x", "mobile": mobile(), "role": "COOK", "propertyIds": [p2]}).status_code == 403)
    check("staff", "caretaker cannot change settings", call("PUT", "/api/settings", token=care, json={"brandName": "Hacked"}).status_code == 403)
    r = call("POST", "/api/staff", token=owner, json={"name": "Lakshmi", "mobile": mobile(), "role": "COOK", "propertyIds": [p1]})
    cook = call("POST", "/api/auth/accept-invite", json={"token": r.json()["inviteLink"].split("token=")[1], "pin": "2468"}).json()["token"]
    check("staff", "cook can see plates", call("GET", f"/api/food/plates?propertyId={p1}", token=cook).status_code == 200)
    check("staff", "cook cannot see tenants", call("GET", "/api/tenants", token=cook).status_code == 403)
    check("staff", "cook cannot see rent", call("GET", "/api/invoices", token=cook).status_code == 403)
    sid = r.json()["staff"]["id"]
    # forgotten PIN: owner resets, old session dies, new link sets a new PIN
    r = call("POST", f"/api/staff/{sid}/reset-pin", token=owner)
    check("staff", "owner resets cook PIN -> new link", r.status_code == 200 and "/join?token=" in r.json()["inviteLink"], r.text[:200])
    time.sleep(0.2)
    check("staff", "old session ends after PIN reset", call("GET", f"/api/food/plates?propertyId={p1}", token=cook).status_code == 401)
    cook = call("POST", "/api/auth/accept-invite", json={"token": r.json()["inviteLink"].split("token=")[1], "pin": "3579"}).json()["token"]
    check("staff", "new PIN works", call("GET", f"/api/food/plates?propertyId={p1}", token=cook).status_code == 200)
    check("staff", "caretaker cannot reset PINs", call("POST", f"/api/staff/{sid}/reset-pin", token=care).status_code == 403)
    call("PATCH", f"/api/staff/{sid}", token=owner, json={"active": False})
    time.sleep(0.2)
    check("staff", "deactivated staff loses access", call("GET", f"/api/food/plates?propertyId={p1}", token=cook).status_code == 401)

    # ---------------------------------------------------------------- ID REGISTER
    section("9. ID checks & police register")
    r = call("POST", f"/api/tenants/{ravi['id']}/id-verification", token=owner, json={"idType": "AADHAAR", "last4": "1234", "address": "Guntur, AP", "consent": True})
    check("idcheck", "verify ID", r.status_code == 200)
    check("idcheck", "consent required", call("POST", f"/api/tenants/{anita['id']}/id-verification", token=owner,
                                              json={"idType": "AADHAAR", "last4": "1234", "address": "x", "consent": False}).status_code == 400)
    check("idcheck", "full number refused", call("POST", f"/api/tenants/{anita['id']}/id-verification", token=owner,
                                                 json={"idType": "AADHAAR", "last4": "123412341234", "address": "x", "consent": True}).status_code == 400)
    reg = call("GET", f"/api/properties/{p1}/police-register", token=owner).json()
    rv = next(x for x in reg if x["tenantId"] == ravi["id"])
    check("idcheck", "register shows masked ID", rv["idMasked"] == "XXXX-1234" and rv["idType"] == "AADHAAR")
    check("idcheck", "printable register", "Tenant register" in call("GET", f"/api/properties/{p1}/police-register/html", token=owner).text)

    # ---------------------------------------------------------------- FOOD
    section("10. Food: plates, menu, skips, cost per plate")
    plates = call("GET", f"/api/food/plates?propertyId={p1}", token=owner).json()
    base = plates["dinner"]
    tomorrow = (TODAY + dt.timedelta(days=1)).isoformat()
    r = call("PUT", "/api/tenant-app/meals", token=ravi_tok, json={"date": tomorrow, "meal": "DINNER", "skip": True})
    check("food", "tenant skips dinner", r.status_code == 200 and r.json()["eating"] is False, r.text[:200])
    call("PUT", "/api/tenant-app/meals", token=ravi_tok, json={"date": tomorrow, "meal": "DINNER", "skip": True})  # idempotent
    p_t = call("GET", f"/api/food/plates?propertyId={p1}&date={tomorrow}", token=owner).json()
    check("food", "cook's count drops by one", p_t["dinner"] == p_t["eaters"] - 1 and p_t["lunch"] == p_t["eaters"], str(p_t))
    check("food", "past date rejected", call("PUT", "/api/tenant-app/meals", token=ravi_tok, json={"date": "2020-01-01", "meal": "LUNCH", "skip": True}).status_code == 400)
    r = call("PUT", f"/api/food/menu/{p1}/1", token=owner, json={"breakfast": "Idli, chutney", "lunch": "Rice, dal, curry", "dinner": "Chapati, paneer"})
    check("food", "edit menu", r.status_code == 200 and r.json()[0]["breakfast"] == "Idli, chutney")
    check("food", "tenant sees menu", call("GET", "/api/tenant-app/menu", token=ravi_tok).json()[0]["lunch"] == "Rice, dal, curry")
    call("POST", "/api/food/purchases", token=owner, json={"propertyId": p1, "item": "Rice 25kg", "amount": 1500})
    cost = call("GET", f"/api/food/cost-per-plate?propertyId={p1}", token=owner).json()
    check("food", "cost per plate computed", float(cost["purchases"]) == 1500 and cost["platesServed"] > 0 and float(cost["costPerPlate"]) > 0, str(cost))
    call("PUT", "/api/settings/features/FOOD?enabled=false", token=owner)
    check("addons", "food off -> 403 FEATURE_DISABLED", call("GET", f"/api/food/plates?propertyId={p1}", token=owner).json().get("code") == "FEATURE_DISABLED")
    call("PUT", "/api/settings/features/FOOD?enabled=true", token=owner)
    check("addons", "food back on, data kept", call("GET", f"/api/food/menu?propertyId={p1}", token=owner).json()[0]["breakfast"] == "Idli, chutney")

    # ---------------------------------------------------------------- EXPENSES
    section("11. Expenses")
    for cat, amt in [("LEASE", 120000), ("ELECTRICITY", 18000), ("SALARY", 30000)]:
        call("POST", "/api/expenses", token=owner, json={"propertyId": p1, "category": cat, "amount": amt, "details": cat.title()}, expect=201)
    check("expenses", "future date rejected", call("POST", "/api/expenses", token=owner, json={"propertyId": p1, "category": "OTHER", "amount": 10,
                                                                                               "spentOn": (TODAY + dt.timedelta(days=3)).isoformat()}).status_code == 400)
    check("expenses", "zero amount rejected", call("POST", "/api/expenses", token=owner, json={"propertyId": p1, "category": "OTHER", "amount": 0}).status_code == 400)
    ex = call("GET", f"/api/expenses?propertyId={p1}", token=owner).json()
    check("expenses", "list with who spent", ex["total"] == 3 and ex["items"][0]["recordedByName"] == "Rama Rao")
    bc = call("GET", f"/api/expenses/by-category?propertyId={p1}", token=owner).json()
    check("expenses", "by category", float(bc["LEASE"]) == 120000, str(bc))

    # ---------------------------------------------------------------- REQUESTS
    section("12. Requests")
    png = bytes.fromhex("89504E470D0A1A0A0000000D49484452000000010000000108060000001F15C4890000000D4944415478DA63F8CFC0F01F0005000201E2F5B5B50000000049454E44AE426082")
    r = call("POST", "/api/tenant-app/requests", token=ravi_tok, data={"category": "WIFI", "description": "Wi-Fi down in room 101"},
             files={"photo": ("p.png", png, "image/png")})
    req = r.json()
    check("requests", "tenant raises with photo", r.status_code == 201 and req["hasPhoto"] and req["status"] == "OPEN", r.text[:200])
    r = call("POST", "/api/tenant-app/requests", token=ravi_tok, data={"category": "WATER", "description": "x"},
             files={"photo": ("evil.png", b"<?php echo 1; ?>", "image/png")})
    check("requests", "fake image rejected (magic bytes)", r.status_code == 400, r.text[:200])
    check("requests", "staff starts", call("POST", f"/api/requests/{req['id']}/start", token=owner).json()["status"] == "IN_PROGRESS")
    check("requests", "invalid transition rejected", call("POST", f"/api/requests/{req['id']}/start", token=owner).status_code == 409)
    check("requests", "staff finishes", call("POST", f"/api/requests/{req['id']}/done", token=owner).json()["status"] == "DONE")
    hist = call("GET", f"/api/tenant-app/requests/{req['id']}/history", token=ravi_tok).json()
    check("requests", "tenant sees every change", [e["status"] for e in hist] == ["OPEN", "IN_PROGRESS", "DONE"], str(hist))
    check("requests", "photo served to staff", call("GET", f"/api/requests/{req['id']}/photo", token=owner).headers.get("Content-Type", "").startswith("image/png"))
    check("requests", "other tenant cannot see it", call("GET", f"/api/tenant-app/requests/{req['id']}/history", token=anita_tok).status_code == 404)
    check("requests", "reply on WhatsApp", call("GET", f"/api/requests/{req['id']}/reply", token=owner).json()["link"].startswith("https://wa.me/91"))

    # ---------------------------------------------------------------- WISHES
    section("13. Wishes")
    w = call("GET", "/api/wishes/today", token=owner).json()
    check("wishes", "birthday today (Ravi) with Telugu wish", any(b["tenantId"] == ravi["id"] and "పుట్టినరోజు" in b["whatsapp"]["text"] and "టీమ్ Sri Rama PG" in b["whatsapp"]["text"]
                                                             for b in w["birthdays"]), str(w)[:300])
    fs = call("GET", "/api/wishes/festivals", token=owner).json()
    check("wishes", "festival list", any(f["code"] == "DIWALI" for f in fs))
    check("wishes", "toggle festival", call("PUT", "/api/wishes/festivals/DIWALI?enabled=false", token=owner).status_code == 200)
    check("wishes", "unknown festival 404", call("PUT", "/api/wishes/festivals/NOPE?enabled=false", token=owner).status_code == 404)
    check("tenant-app", "birthday wish in tenant app", call("GET", "/api/tenant-app/me", token=ravi_tok).json().get("birthdayWish") is not None)

    # ---------------------------------------------------------------- DASHBOARD & INSIGHTS
    section("14. Owner home & insights")
    d = call("GET", "/api/dashboard", token=owner).json()
    check("dashboard", "rent at a glance", float(d["rent"]["collected"]) > 0 and float(d["rent"]["due"]) > 0, str(d["rent"]))
    check("dashboard", "needs-you counts", d["needsYou"]["birthdaysToday"] >= 1 and d["needsYou"]["idsToVerify"] >= 1)
    check("dashboard", "daily summary to owner WhatsApp", "wa.me/919876500000" in d["dailySummary"]["link"])
    dp = call("GET", f"/api/dashboard?propertyId={p2}", token=owner).json()
    check("dashboard", "property switcher scopes numbers", float(dp["rent"]["invoiced"]) == 0, str(dp["rent"]))
    ins = call("GET", "/api/insights", token=owner).json()
    keys = {m["key"] for m in ins["keyNumbers"]}
    check("insights", "four key numbers", keys == {"collectionRatePct", "occupancyPct", "profit", "avgDaysToCollect"}, str(keys))
    check("insights", "findings: empty beds cost", any("empty bed" in f for f in ins["findings"]), str(ins["findings"]))
    check("insights", "property comparison", len(ins["properties"]) == 2)

    # ---------------------------------------------------------------- AUDIT
    section("15. Audit log")
    a = call("GET", "/api/audit?size=200", token=owner).json()
    actions = {e["action"] for e in a["items"]}
    check("audit", "actions recorded", {"TENANT_ADDED", "PAYMENT_MARKED_PAID", "PAYMENT_CONFIRMED", "ID_VERIFIED", "STAFF_INVITED"} <= actions, str(sorted(actions))[:300])
    check("audit", "ID digits never in log", not any("1234" in (e.get("details") or "") for e in a["items"] if e["action"] == "ID_VERIFIED"))
    check("audit", "only owner reads audit", call("GET", "/api/audit", token=care).status_code == 403)

    # ---------------------------------------------------------------- MOVE OUT & TENANT ISOLATION
    section("16. Move-out & cross-org isolation")
    r = call("POST", f"/api/tenants/{anita['id']}/move-out", token=owner, json={"depositRefunded": True})
    check("tenants", "move out frees bed", r.json()["status"] == "LEFT")
    time.sleep(0.2)
    check("tenant-app", "moved-out tenant loses app access", call("GET", "/api/tenant-app/me", token=anita_tok).status_code == 401)
    other = call("POST", "/api/auth/register", json={"pgName": "Other PG", "ownerName": "O", "mobile": mobile(), "pin": "4826"}).json()["token"]
    check("security", "other org cannot read tenant", call("GET", f"/api/tenants/{ravi['id']}", token=other).status_code == 404)
    check("security", "other org cannot read receipt", call("GET", f"/api/receipts/{pr2['receipt']['id']}", token=other).status_code == 404)
    check("security", "other org cannot pay invoice", call("POST", f"/api/invoices/{inv0['id']}/mark-paid", token=other).status_code == 404)
    check("security", "other org cannot add room to my PG", call("POST", f"/api/properties/{p1}/rooms", token=other, json={"name": "X"}).status_code == 404)
    check("security", "SQL-ish search is harmless", call("GET", "/api/tenants/search?q=%27%3B%20drop%20table%20tenants%3B--", token=owner).status_code == 200)
    check("security", "health endpoint public", call("GET", "/actuator/health/readiness").json().get("status") == "UP")

    # ---------------------------------------------------------------- INTERNAL / OPS
    section("17. Ops endpoints (scheduler job, owner PIN recovery)")
    jobs, admin = os.environ.get("JOBS_TOKEN"), os.environ.get("ADMIN_TOKEN")
    check("ops", "job endpoint rejects missing token", call("POST", "/internal/jobs/generate-invoices").status_code in (401, 404))
    if jobs:
        r = call("POST", "/internal/jobs/generate-invoices", headers={"X-Jobs-Token": jobs})
        check("ops", "scheduler job runs (idempotent)", r.status_code == 200 and "created" in r.json(), r.text[:200])
        check("ops", "wrong job token = 401", call("POST", "/internal/jobs/generate-invoices", headers={"X-Jobs-Token": "x" * 30}).status_code == 401)
    if admin:
        r = call("POST", "/internal/admin/owner-pin-reset", headers={"X-Admin-Token": admin}, json={"mobile": owner_mobile})
        check("ops", "support resets owner PIN", r.status_code == 200 and "/join?token=" in r.json()["setPinLink"], r.text[:200])
        time.sleep(0.2)
        check("ops", "old owner PIN rejected", call("POST", "/api/auth/login", json={"mobile": owner_mobile, "pin": "4826"}).status_code == 401)
        r2 = call("POST", "/api/auth/accept-invite", json={"token": r.json()["setPinLink"].split("token=")[1], "pin": "7350"})
        check("ops", "owner sets new PIN and logs in", r2.status_code == 200 and r2.json()["role"] == "OWNER")

    # ---------------------------------------------------------------- SUMMARY
    passed = sum(1 for r in RESULTS if r[2])
    print(f"\n{passed}/{len(RESULTS)} checks passed")
    by_mod = {}
    for m, n, ok, _ in RESULTS:
        by_mod.setdefault(m, [0, 0]); by_mod[m][0 if ok else 1] += 1
    for m, (ok, bad) in by_mod.items():
        print(f"  {m:12s} {ok:3d} pass {bad:3d} fail")
    return 0 if passed == len(RESULTS) else 1


if __name__ == "__main__":
    sys.exit(main())
