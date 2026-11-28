#!/usr/bin/env python3
"""Print markdown tables from stress/results/*.json (written by modules.js)."""
import glob, json, os
order = ["auth", "beds", "tenants", "rent", "receipts", "food", "expenses", "requests", "insights", "tenantapp", "mixed"]
files = {os.path.basename(f)[:-5]: f for f in glob.glob(os.path.join(os.path.dirname(__file__), "results", "*.json"))}
print("| Module | 10 VU rps / p95 | 25 VU rps / p95 | 50 VU rps / p95 | 100 VU rps / p95 / p99 | Errors | Checks |")
print("|---|---|---|---|---|---|---|")
for m in order:
    if m not in files: continue
    d = json.load(open(files[m]))
    st = {s["vus"]: s for s in d["steps"]}
    cells = [f"{st[v]['rps']:.0f} / {st[v]['p95']:.0f} ms" for v in (10, 25, 50)]
    s = st[100]
    cells.append(f"{s['rps']:.0f} / {s['p95']:.0f} / {s['p99']:.0f} ms")
    err = max(x["errorRate"] for x in d["steps"])
    print(f"| {m} | " + " | ".join(cells) + f" | {err:.2f}% | {d['checksPassRate']*100:.2f}% |")
