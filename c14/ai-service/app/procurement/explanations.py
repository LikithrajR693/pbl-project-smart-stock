"""
Explanations for procurement recommendations (Prompt 21).

Pure Python, standard library only. Stateless: it receives one recommendation
"item" and returns a structured explanation. It explains; it never changes a
recommendation, stock or money, and it never invents a number. Every sentence
is built from values present in the item. If a value is missing, that part of
the explanation is simply left out (or listed under 'uncertainty').

ITEM CONTRACT (what the CAPI engine of Prompt 20 should return per product)
Required : store_id, product_id, product_name
Optional : unit, priority (CRITICAL|HIGH|MEDIUM|LOW), raps_score, raps_factors
           [{name, contribution}], current_stock, minimum_stock_level,
           avg_daily_sales, days_until_stockout, lead_time_days,
           incoming_quantity, recommended_quantity, order_by_date (date),
           quantity: {demand_basis, cover_days, demand_per_day_used,
                      demand_over_cover, safety_stock, seasonal_uplift,
                      target_stock, cap_applied ('budget'|'storage'|None),
                      cap_quantity, rounding_unit},
           data_quality: {sales_days_available, forecast_method,
                          forecast_mape_pct},
           supplier_reliability, price_trend (the Prompt 19 response),
           seasonal_events [{event_name, event_date, expected_change_pct,
                             basis_years, note}]

Data 'kind' labels: RECORDED (our database), OBSERVED (real market price),
CALCULATED (derived from records), FORECAST (an estimate).
"""
from __future__ import annotations

from datetime import date
from typing import Any, Dict, List, Optional

SEASONAL_LOOKAHEAD_DAYS = 30
SHORT_HISTORY_DAYS = 28
VERY_SHORT_HISTORY_DAYS = 14
MAPE_MEDIUM = 10.0
MAPE_HIGH = 20.0
QTY_TOLERANCE = 0.01


# ----------------------------------------------------------------- helpers
def fmt_num(x: Optional[float], digits: int = 1) -> str:
    if x is None:
        return "n/a"
    s = f"{float(x):.{digits}f}"
    if "." in s:
        s = s.rstrip("0").rstrip(".")
    return s


def fmt_days(x: Optional[float]) -> str:
    n = fmt_num(x)
    return f"{n} day" if n == "1" else f"{n} days"


def fmt_qty(x: Optional[float], unit: Optional[str]) -> str:
    return f"{fmt_num(x, 2)} {unit or ''}".strip()


def days_until_stockout(item: Dict[str, Any]) -> Optional[float]:
    """Use the engine's value; otherwise stock / average daily sales."""
    d = item.get("days_until_stockout")
    if d is not None:
        return float(d)
    stock, avg = item.get("current_stock"), item.get("avg_daily_sales")
    if stock is not None and avg is not None and avg > 0:
        return float(stock) / float(avg)
    return None


def price_evaluable(pt: Optional[Dict[str, Any]]) -> bool:
    """A Prompt 19 result we can safely talk about: data present, trend measured, not stale."""
    if not pt or pt.get("status") != "OK":
        return False
    trend, latest = pt.get("trend") or {}, pt.get("latest_observation") or {}
    return (
        trend.get("status") == "OK"
        and trend.get("direction") in ("INCREASING", "DECREASING", "STABLE")
        and trend.get("percent_change_over_window") is not None
        and trend.get("window_days") is not None
        and latest.get("kind") == "OBSERVED"
        and latest.get("is_stale") is False
        and all(latest.get(key) is not None for key in
                ("market", "modal_price", "unit", "observation_date", "source"))
    )


def _upcoming_events(item, as_of, within_days):
    out = []
    for ev in item.get("seasonal_events") or []:
        ed = ev.get("event_date")
        if not isinstance(ed, date) or ev.get("expected_change_pct") is None:
            continue
        if (ev.get("basis_years") or 0) < 1:      # no past evidence -> not used
            continue
        if 0 <= (ed - as_of).days <= within_days:
            out.append(ev)
    return out


# -------------------------------------------------------- why selected
def _why_selected(item, as_of) -> List[str]:
    unit, stock = item.get("unit"), item.get("current_stock")
    lead, minl = item.get("lead_time_days"), item.get("minimum_stock_level")
    days = days_until_stockout(item)
    out: List[str] = []

    if stock is not None and stock <= 0:
        out.append("The product is out of stock.")
    elif days is not None:
        line = f"At the current sales rate, stock lasts about {fmt_days(days)}"
        if lead is not None:
            line += f", and delivery from the supplier takes {fmt_days(lead)}"
            if days < lead:
                line += (f", so you could be without stock for about {fmt_days(lead - days)} "
                         "even if you order today")
        out.append(line + ".")
    if minl and stock is not None and 0 < stock <= minl:
        out.append(f"Stock ({fmt_qty(stock, unit)}) is at or below the minimum level you set "
                   f"({fmt_qty(minl, unit)}).")
    inc = item.get("incoming_quantity") or 0
    if inc > 0:
        out.append(f"{fmt_qty(inc, unit)} is already on order but not yet received; "
                   "it is subtracted from the quantity below.")

    pt = item.get("price_trend")
    if price_evaluable(pt) and pt["trend"].get("direction") == "INCREASING":
        t, lo = pt["trend"], pt["latest_observation"]
        out.append(
            f"Recorded wholesale prices for {pt['commodity']} at {lo['market']} rose about "
            f"{fmt_num(t['percent_change_over_window'])}% over {t['window_days']} days "
            f"(latest {fmt_num(lo['modal_price'], 2)} {lo['unit']} on {lo['observation_date']}, "
            f"source: {lo['source']}). This is a market price, not your supplier's quote.")

    for ev in _upcoming_events(item, as_of, SEASONAL_LOOKAHEAD_DAYS):
        if ev["expected_change_pct"] > 0:
            out.append(
                f"{ev.get('event_name', 'An event')} is on {ev['event_date']}. In comparable past "
                f"periods your sales rose about {fmt_num(ev['expected_change_pct'])}% "
                f"(based on {ev.get('basis_years')} past year(s) of your records).")
    return out


# ------------------------------------------------------- why priority
def _why_priority(item) -> Dict[str, Any]:
    unit, stock = item.get("unit"), item.get("current_stock")
    lead, minl = item.get("lead_time_days"), item.get("minimum_stock_level")
    days = days_until_stockout(item)
    reasons: List[str] = []

    if stock is not None and stock <= 0:
        reasons.append("Stock is zero.")
    elif days is not None and lead is not None:
        if days < lead:
            reasons.append(f"Stock lasts about {fmt_days(days)}, shorter than the "
                           f"{fmt_num(lead, 0)}-day delivery time.")
        else:
            reasons.append(f"Stock lasts about {fmt_days(days)}, longer than the "
                           f"{fmt_num(lead, 0)}-day delivery time (margin about {fmt_days(days - lead)}).")
    elif days is not None:
        reasons.append(f"Stock lasts about {fmt_days(days)}; no delivery time is recorded.")
    if minl and stock is not None:
        reasons.append(f"Stock is {'at or below' if stock <= minl else 'above'} the minimum level "
                       f"({fmt_qty(stock, unit)} vs {fmt_qty(minl, unit)}).")

    factors = sorted((f for f in item.get("raps_factors") or [] if f.get("contribution") is not None),
                     key=lambda f: f["contribution"], reverse=True)[:3]
    top = [f"{f['name']}: {fmt_num(f['contribution'], 2)}" for f in factors]
    return {
        "priority": item.get("priority"),
        "raps_score": item.get("raps_score"),
        "reasons": reasons,
        "top_score_factors": top,
        "note": "The priority label comes from the procurement engine; the points above are the "
                "facts it was based on." if item.get("priority") else None,
    }


# ----------------------------------------------------------- quantity
def _quantity(item, warnings: List[str]) -> Dict[str, Any]:
    unit, rec = item.get("unit"), item.get("recommended_quantity")
    q = item.get("quantity") or {}
    stock, inc = item.get("current_stock"), item.get("incoming_quantity") or 0
    steps: List[Dict[str, Any]] = []

    def step(label, value, text):
        steps.append({"label": label, "value": value, "text": text})

    if not q or q.get("target_stock") is None or stock is None:
        warnings.append("The calculation breakdown was not supplied, so the quantity cannot be explained step by step.")
        return {"recommended_quantity": rec, "unit": unit, "steps": steps}

    dem = q.get("demand_over_cover")
    if dem is not None:
        basis = q.get("demand_basis")
        how = ""
        if q.get("demand_per_day_used") is not None and q.get("cover_days") is not None:
            how = (f" ({fmt_num(q['demand_per_day_used'], 2)} {unit or ''}/day x "
                   f"{fmt_num(q['cover_days'], 0)} days)").replace("  ", " ")
        step("Expected demand", dem,
             f"Expected demand over the period the order must cover: {fmt_qty(dem, unit)}{how}"
             + (f", based on {basis}." if basis else "."))
    if q.get("safety_stock"):
        step("Safety stock", q["safety_stock"], f"+ Safety stock: {fmt_qty(q['safety_stock'], unit)}.")
    if q.get("seasonal_uplift"):
        step("Seasonal uplift", q["seasonal_uplift"],
             f"+ Extra for expected seasonal demand: {fmt_qty(q['seasonal_uplift'], unit)}.")
    target = q["target_stock"]
    step("Target stock", target, f"= Stock you should have: {fmt_qty(target, unit)}.")
    step("Current stock", stock, f"- Stock on hand: {fmt_qty(stock, unit)}.")
    if inc:
        step("Incoming", inc, f"- Already ordered, not yet received: {fmt_qty(inc, unit)}.")
    shortfall = target - stock - inc
    step("Shortfall", shortfall, f"= Shortfall: {fmt_qty(max(shortfall, 0), unit)}."
         + (" No purchase needed." if shortfall <= 0 else ""))

    # consistency checks: show a warning instead of hiding a mismatch
    parts = [q.get(k) or 0 for k in ("demand_over_cover", "safety_stock", "seasonal_uplift")]
    if q.get("demand_over_cover") is not None and abs(sum(parts) - target) > QTY_TOLERANCE:
        warnings.append("Demand + safety stock + seasonal uplift does not equal the target stock; "
                        "check the procurement engine.")
    expected = max(shortfall, 0.0)
    cap = q.get("cap_quantity")
    if q.get("cap_applied") and cap is not None:
        step("Limit", cap, f"Limited by your {q['cap_applied']}: at most {fmt_qty(cap, unit)}.")
        expected = min(expected, cap)
    ru = q.get("rounding_unit")
    if ru:
        step("Rounding", ru, f"Rounded to a multiple of {fmt_qty(ru, unit)}.")
    allowed = (ru or 0) + QTY_TOLERANCE
    if rec is not None and abs(rec - expected) > allowed:
        warnings.append(f"The steps give about {fmt_qty(expected, unit)} but the recommendation is "
                        f"{fmt_qty(rec, unit)}; check the procurement engine.")
    if rec is not None:
        step("Recommended", rec, f"Recommended purchase: {fmt_qty(rec, unit)}.")
    return {"recommended_quantity": rec, "unit": unit, "steps": steps}


# ---------------------------------------------------------- data used
def _data_used(item, as_of) -> List[Dict[str, Any]]:
    unit, dq = item.get("unit"), item.get("data_quality") or {}
    rows: List[Dict[str, Any]] = []

    def add(name, value, kind, source=None, date_=None):
        rows.append({"name": name, "value": value, "kind": kind, "source": source, "as_of": date_})

    if item.get("current_stock") is not None:
        add("Current stock", fmt_qty(item["current_stock"], unit), "RECORDED", "stock ledger", as_of)
    if item.get("minimum_stock_level") is not None:
        add("Minimum stock level", fmt_qty(item["minimum_stock_level"], unit), "RECORDED", "product settings")
    if item.get("incoming_quantity"):
        add("Incoming (ordered, not received)", fmt_qty(item["incoming_quantity"], unit), "RECORDED", "purchase orders")
    if item.get("lead_time_days") is not None:
        add("Delivery time", f"{fmt_num(item['lead_time_days'], 0)} days", "RECORDED", "product / supplier settings")
    if item.get("avg_daily_sales") is not None:
        n = dq.get("sales_days_available")
        add("Average daily sales", f"{fmt_num(item['avg_daily_sales'], 2)} {unit or ''}/day".strip(),
            "CALCULATED", "sales invoices" + (f" ({n} days of history)" if n is not None else ""))
    if dq.get("forecast_method"):
        add("Demand forecast", dq["forecast_method"], "FORECAST", "AI service")
    pt = item.get("price_trend")
    if pt and pt.get("status") == "OK":
        lo = pt["latest_observation"]
        add(f"Market price ({lo['market']})", f"{fmt_num(lo['modal_price'], 2)} {lo['unit']}", "OBSERVED",
            lo["source"], lo["observation_date"])
        t = pt.get("trend") or {}
        if t.get("status") == "OK":
            add("Market price trend", f"{t['direction']} ({fmt_num(t['percent_change_over_window'])}% "
                f"over {t['window_days']} days)", "CALCULATED", "recorded market prices", lo["observation_date"])
        f = pt.get("forecast") or {}
        if f.get("status") == "AVAILABLE":
            add("Market price forecast", f"{fmt_num(f['interval_low'], 2)} to {fmt_num(f['interval_high'], 2)} "
                f"{f.get('unit') or ''} on {f['target_date']}".replace("  ", " "), "FORECAST",
                f"price model ({f['method']})", lo["observation_date"])
    for ev in _upcoming_events(item, as_of, SEASONAL_LOOKAHEAD_DAYS):
        add(f"Seasonal event: {ev.get('event_name', 'event')}",
            f"{fmt_num(ev['expected_change_pct'])}% demand change", "CALCULATED",
            f"your sales in {ev.get('basis_years')} past year(s)", ev["event_date"])
    return rows


# -------------------------------------------------------- uncertainty
def _uncertainty(item, as_of) -> Dict[str, Any]:
    dq = item.get("data_quality") or {}
    points: List[str] = []
    score = 0

    days = dq.get("sales_days_available")
    if days is not None and days < SHORT_HISTORY_DAYS:
        points.append(f"Only {days} days of sales history; demand estimates are rough.")
        score += 2 if days < VERY_SHORT_HISTORY_DAYS else 1
    mape = dq.get("forecast_mape_pct")
    if dq.get("forecast_method") and mape is not None:
        points.append(f"Past forecasts for this product were off by about {fmt_num(mape)}% on average.")
        score += 2 if mape >= MAPE_HIGH else 1 if mape >= MAPE_MEDIUM else 0
    elif not dq.get("forecast_method"):
        points.append("No demand forecast was available; recent average sales was used instead.")
        score += 1
    if item.get("supplier_reliability") is None:
        points.append("No supplier reliability data; the delivery time is assumed to be exact.")

    pt = item.get("price_trend")
    if pt and pt.get("status") == "OK":
        points.append("Market prices are wholesale commodity prices and may differ from your supplier's quote.")
        if (pt.get("latest_observation") or {}).get("is_stale"):
            points.append("The latest market price is out of date, so it was not used as a reason.")
            score += 1
        f = pt.get("forecast") or {}
        if f.get("status") == "AVAILABLE":
            points.append(f"The price forecast is an estimate ({f['confidence']} confidence), not a confirmed price.")
        elif f.get("status") == "WITHHELD":
            points.append("No price forecast: " + (f.get("reasons") or ["not enough data"])[0])
    for ev in _upcoming_events(item, as_of, SEASONAL_LOOKAHEAD_DAYS):
        if ev.get("basis_years") == 1:
            points.append(f"The {ev.get('event_name', 'seasonal')} estimate rests on a single past year.")
            score += 1
        if ev.get("note"):
            points.append(str(ev["note"]))
    points.append("Sudden changes in demand or supply cannot be predicted from past data.")

    level = "HIGH" if score >= 3 else "MEDIUM" if score >= 1 else "LOW"
    return {"level": level, "points": points}


# ------------------------------------------------------------- public
def build_explanation(item: Dict[str, Any], as_of: Optional[date] = None) -> Dict[str, Any]:
    for key in ("store_id", "product_id", "product_name"):
        if item.get(key) is None:
            raise ValueError(f"'{key}' is required")
    as_of = as_of or date.today()
    unit, rec, name = item.get("unit"), item.get("recommended_quantity"), item["product_name"]
    warnings: List[str] = []

    if rec is None:
        headline = f"No quantity recommendation available for {name}."
    elif rec > 0:
        headline = f"Order about {fmt_qty(rec, unit)} of {name}"
        if item.get("order_by_date"):
            headline += f" by {item['order_by_date']}"
        headline += "."
    else:
        headline = f"No purchase needed now for {name}."

    why = _why_selected(item, as_of)
    if not why:
        warnings.append("No specific trigger was supplied for this recommendation.")
    return {
        "store_id": item["store_id"], "product_id": item["product_id"], "product_name": name,
        "generated_for_date": as_of, "headline": headline,
        "why_selected": why, "why_priority": _why_priority(item),
        "quantity": _quantity(item, warnings),
        "data_used": _data_used(item, as_of), "uncertainty": _uncertainty(item, as_of),
        "warnings": warnings,
    }


def build_explanations(items, as_of: Optional[date] = None) -> List[Dict[str, Any]]:
    return [build_explanation(i, as_of) for i in items]
