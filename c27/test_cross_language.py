"""Cross-service consistency: Java dashboard StockAlertClassifier (executed) vs Python stockout priority (executed)."""
import csv, sys
from collections import Counter
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ai-service"))

from app.procurement.stockout import StockoutConfig, StockoutInput, analyze_product, PRIORITY_RANK
rows = list(csv.DictReader(open(sys.argv[1] if len(sys.argv) > 1 else "java_alert_cases.csv")))
cfg = StockoutConfig(); table = Counter(); problems = []
for r in rows:
    qty, mn, sold, win = float(r["qty"]), float(r["min"]), float(r["sold"]), int(r["windowDays"])
    lead = float(r["lead"]) if r["lead"] else None
    rate = round(sold / win, 6)                               # same 6-decimal average the Java code uses
    res = analyze_product(StockoutInput(int(r["id"]), "p", "u", qty, avg_daily_sales=rate, lead_time_days=lead, min_stock_level=mn), cfg)
    j, p = r["javaLevel"], res.priority; table[(j, p)] += 1
    ok = (p == "CRITICAL") if j == "CRITICAL" else (p in ("HIGH", "MEDIUM")) if j == "LOW" else (p != "CRITICAL")
    if not ok: problems.append((r, p))
print("Java level x Python priority (20,000 random products, no forecast, no incoming):")
for (j, p), n in sorted(table.items()): print(f"  Java {j:8} -> Python {p:8} {n}")
print(f"\nDisagreements with the expected mapping: {len(problems)}")
for r, p in problems[:5]: print("  ", r, "->", p)
