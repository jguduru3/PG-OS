#!/usr/bin/env python3
"""
Seed a realistic demo PG through the public API (same data as the client demo):
Sri Rama PG, two branches, ~60 beds, six months of rent history, claims,
requests, expenses, menu, staff and a birthday today.

    pip install requests
    API=http://localhost:8080 python3 tools/seed_demo.py
Owner login: 9000012345 / PIN 4826. Prints tenant app links at the end.
"""
import datetime as dt
import os
import random
import sys

import requests

API = os.environ.get("API", "http://localhost:8080")
OWNER_MOBILE = os.environ.get("OWNER_MOBILE", "9000012345")
random.seed(7)
S = requests.Session()

FIRST = ["Ravi", "Sai Priya", "Vamsi", "Nikhil", "Imran", "Meghana", "Divya", "Farhan", "Karthik", "Lakshmi", "Arjun", "Sneha",
         "Harsha", "Anil", "Pooja", "Rahul", "Kiran", "Swathi", "Teja", "Bhavana", "Rohit", "Aditya", "Keerthi", "Manoj",
         "Sravani", "Vikram", "Deepak", "Anusha", "Gopi", "Naveen", "Pranav", "Ritu", "Sameer", "Tanvi", "Uday", "Yamini",
         "Ajay", "Bindu", "Chaitanya", "Dinesh", "Esha", "Ganesh", "Hema", "Ishaan", "Jyothi", "Kalyan", "Lohith", "Madhu",
         "Nandini", "Omkar", "Pavan", "Rakesh", "Sowmya", "Tarun", "Varun", "Yash"]
LAST = ["Kumar", "Reddy", "Krishna", "Bandi", "Khan", "Rao", "Sharma", "Ali", "Teja", "Naidu", "Varma", "Gupta", "Patel", "Chowdary"]


def call(method, path, token=None, **kw):
    h = kw.pop("headers", {})
    if token:
        h["Authorization"] = "Bearer " + token
    r = S.request(method, API + path, headers=h, timeout=30, **kw)
    if r.status_code >= 400:
        raise SystemExit(f"{method} {path} -> {r.status_code} {r.text[:300]}")
    return r.json() if r.content and "json" in r.headers.get("content-type", "") else r.text


def main():
    today = dt.date.today()
    r = S.post(API + "/api/auth/login", json={"mobile": OWNER_MOBILE, "pin": "4826"})
    if r.ok:
        print("Demo owner already exists; log in with", OWNER_MOBILE, "/ 4826")
        return
    owner = call("POST", "/api/auth/register", json={"pgName": "Sri Rama PG", "ownerName": "Srinivas Rao", "mobile": OWNER_MOBILE, "pin": "4826", "language": "en"})["token"]
    call("PUT", "/api/settings", owner, json={"brandName": "Sri Rama PG", "brandColor": "#1f3a5f", "upiId": "sriramapg@okhdfcbank",
                                              "whatsappNumber": "9000012345", "landlordName": "Srinivas Rao", "landlordPan": "ABCPR1234K"})
    props = {}
    for name, addr in [("Madhapur", "Plot 12, Ayyappa Society, Madhapur, Hyderabad"), ("Gachibowli", "Road 4, Indira Nagar, Gachibowli, Hyderabad")]:
        props[name] = call("POST", "/api/properties", owner, json={"name": name, "address": addr})["id"]

    beds = []  # (bed id, rent)
    layout = {"Madhapur": [(1, 5), (2, 5), (3, 3)], "Gachibowli": [(1, 4), (2, 4)]}
    for pname, floors in layout.items():
        for floor, nrooms in floors:
            for k in range(1, nrooms + 1):
                rent = random.choice([7500, 8500, 8500, 10500])
                res = call("POST", f"/api/properties/{props[pname]}/rooms", owner, json={
                    "name": f"{floor}{k:02d}", "floor": str(floor), "beds": [{"label": c, "monthlyRent": rent} for c in "ABC"]})
                beds += [(b, rent) for b in res["bedIds"]]
    print(f"{len(beds)} beds")

    random.shuffle(beds)
    filled = beds[: int(len(beds) * 0.9)]
    tenants = []
    used = set()
    for i, (bed, rent) in enumerate(filled):
        while True:
            name = f"{random.choice(FIRST)} {random.choice(LAST)}"
            if name not in used:
                used.add(name); break
        months_ago = random.choice([1, 2, 3, 4, 5, 6, 8, 12])
        move_in = (today.replace(day=1) - dt.timedelta(days=30 * months_ago)).replace(day=random.randint(1, 20))
        dob = dt.date(random.randint(1996, 2004), random.randint(1, 12), random.randint(1, 28))
        if i == 0:
            dob = dob.replace(month=today.month, day=today.day)  # birthday today
        t = call("POST", "/api/tenants", owner, json={"bedId": bed, "name": name, "phone": "9" + str(random.randint(100000000, 999999999)),
                                                     "language": random.choice(["te", "te", "en", "hi"]), "dateOfBirth": dob.isoformat(),
                                                     "moveInDate": move_in.isoformat(), "depositAmount": rent, "mealsEnabled": random.random() > .15})
        tenants.append(t)
    print(f"{len(tenants)} tenants")

    # rent history: create invoices for the past months, pay them all
    for back in range(5, 0, -1):
        m = (today.replace(day=1) - dt.timedelta(days=28 * back)).strftime("%Y-%m")
        call("POST", f"/api/invoices/generate?month={m}", owner)
    for back in range(5, 0, -1):
        m = (today.replace(day=1) - dt.timedelta(days=28 * back)).strftime("%Y-%m")
        for pid in props.values():
            page = call("GET", f"/api/invoices?propertyId={pid}&month={m}&size=200", owner)
            for inv in page["items"]:
                if inv["status"] != "PAID":
                    call("POST", f"/api/invoices/{inv['id']}/mark-paid", owner, json={"method": random.choice(["UPI", "UPI", "CASH"])})
    # this month: ~85% paid, a few overdue, two tenants say they've paid
    cur = today.strftime("%Y-%m")
    call("POST", f"/api/invoices/generate?month={cur}", owner)
    unpaid = []
    for pid in props.values():
        for inv in call("GET", f"/api/invoices?propertyId={pid}&month={cur}&size=200", owner)["items"]:
            if inv["status"] == "PAID":
                continue
            if random.random() < 0.85:
                call("POST", f"/api/invoices/{inv['id']}/mark-paid", owner, json={"method": "UPI", "reference": f"UTR{random.randint(10**9, 10**10)}"})
            else:
                unpaid.append(inv)
    links = []
    for inv in unpaid[:2]:
        link = call("POST", f"/api/tenants/{inv['tenantId']}/app-link", owner)["link"]
        ttok = call("POST", "/api/auth/tenant", json={"token": link.rsplit("/", 1)[1]})["token"]
        call("POST", f"/api/tenant-app/invoices/{inv['id']}/claim", ttok, json={"reference": f"UPI {random.randint(1000, 9999)}"})
        links.append((inv["tenantName"], link))

    # ID checks for most tenants, notice for two
    for t in tenants[: int(len(tenants) * 0.9)]:
        call("POST", f"/api/tenants/{t['id']}/id-verification", owner, json={"idType": "AADHAAR", "last4": f"{random.randint(1000, 9999)}", "address": "Hyderabad, Telangana", "consent": True})
    for t in tenants[-2:]:
        call("POST", f"/api/tenants/{t['id']}/notice", owner, json={"moveOutDate": (today + dt.timedelta(days=5)).isoformat()})

    # requests from tenants
    for t, (cat, text) in zip(tenants[3:6], [("WIFI", "Wi-Fi keeps dropping on the 2nd floor after 10 pm."), ("WATER", "No hot water in the morning."), ("CLEANING", "Bathroom needs cleaning.")]):
        link = call("POST", f"/api/tenants/{t['id']}/app-link", owner)["link"]
        ttok = call("POST", "/api/auth/tenant", json={"token": link.rsplit("/", 1)[1]})["token"]
        rq = call("POST", "/api/tenant-app/requests", ttok, data={"category": cat, "description": text})
        if cat == "CLEANING":
            call("POST", f"/api/requests/{rq['id']}/done", owner)
        links.append((t["name"], link))

    # expenses, food
    for pid in props.values():
        for cat, amt, det in [("LEASE", 150000, "Building lease"), ("ELECTRICITY", 22400, "TSSPDCL bill"), ("SALARY", 46000, "Staff salaries"),
                              ("INTERNET", 3000, "ACT Fibernet"), ("MAINTENANCE", 2200, "Geyser repair"), ("CLEANING", 4500, "Housekeeping supplies")]:
            call("POST", "/api/expenses", owner, json={"propertyId": pid, "category": cat, "amount": amt, "details": det, "spentOn": today.replace(day=min(today.day, 3)).isoformat()})
        menu = [("Idli, sambar", "Rice, dal, bendi fry", "Chapati, paneer curry"), ("Poha", "Rice, sambar, cabbage", "Chapati, dal fry"),
                ("Upma", "Veg biryani, raita", "Rice, rasam, egg curry"), ("Dosa, chutney", "Rice, dal, aloo fry", "Chapati, mix veg"),
                ("Pongal", "Rice, sambar, beans", "Chicken curry, rice"), ("Puri, aloo", "Rice, dal, curd", "Chapati, chana masala"),
                ("Idli, vada", "Chicken biryani", "Rice, rasam, fry")]
        for d, (b, l, n) in enumerate(menu, start=1):
            call("PUT", f"/api/food/menu/{pid}/{d}", owner, json={"breakfast": b, "lunch": l, "dinner": n})
        for item, amt in [("Rice 25 kg", 1450), ("Vegetables", 2100), ("Milk and curd", 1800), ("Dal and oil", 2600)]:
            call("POST", "/api/food/purchases", owner, json={"propertyId": pid, "item": item, "amount": amt})

    # staff
    call("POST", "/api/staff", owner, json={"name": "Suresh", "mobile": "9000011111", "role": "CARETAKER", "propertyIds": [props["Madhapur"]]})
    call("POST", "/api/staff", owner, json={"name": "Anjamma", "mobile": "9000022222", "role": "COOK", "propertyIds": list(props.values())})

    print("\nOwner login:", OWNER_MOBILE, "/ PIN 4826")
    for name, link in links:
        print(f"Tenant app for {name}: {link}")


if __name__ == "__main__":
    sys.exit(main())
