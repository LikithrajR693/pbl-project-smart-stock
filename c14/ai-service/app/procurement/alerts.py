"""
Alert generation and duplicate prevention (Prompt 21).

Pure Python, standard library only. The AI service is stateless and read-only:
it decides which alerts are *currently true* and which of them are new. The
Spring Boot backend stores them (database/006_notifications.sql). Duplicates
are prevented twice: here, with reconcile(), and in MySQL, with a unique index
on active alerts.

Alert types (at most ONE stock-level alert per product, highest wins):
  CRITICAL_STOCK    out of stock (and sold recently / has a minimum), or stock
                    runs out before a new order could arrive
  STOCKOUT_WARNING  estimated to run out within delivery time + buffer days
  LOW_STOCK         at or below the minimum level the owner set
  PRICE_TREND       recorded market price clearly rising or falling (Prompt 19)
  SEASONAL_DEMAND   an upcoming event with measured demand growth in the
                    owner's own past sales (never invented)

Dedupe key = "<store>:<product>:<type>[:<suffix>]".
An alert stays "active" (not repeated) until the condition is gone; then
reconcile() tells the backend to resolve it, and a later recurrence creates a
fresh alert. Same item contract as explanations.py.
"""
from __future__ import annotations

import math
import re
from dataclasses import dataclass
from datetime import date, timedelta
from typing import Any, Dict, Iterable, List, Optional, Set

from app.procurement.explanations import (
    days_until_stockout, fmt_days, fmt_num, fmt_qty, price_evaluable,
)

STOCK_TYPES = ("CRITICAL_STOCK", "STOCKOUT_WARNING", "LOW_STOCK")
PRICE_TYPE = "PRICE_TREND"
SEASONAL_TYPE = "SEASONAL_DEMAND"


@dataclass(frozen=True)
class AlertConfig:
    stockout_warning_buffer_days: float = 3.0   # warn when cover <= lead time + this
    seasonal_warning_days: int = 21             # warn this many days before an event
    seasonal_min_change_pct: float = 10.0       # ignore smaller expected changes


DEFAULT_ALERT_CONFIG = AlertConfig()


def make_key(store_id, product_id, alert_type: str, suffix: Optional[str] = None) -> str:
    key = f"{store_id}:{product_id}:{alert_type}"
    return f"{key}:{suffix}" if suffix else key


def _slug(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-")[:60] or "event"


def _alert(item, alert_type, severity, title, message, details, as_of, suffix=None) -> Dict[str, Any]:
    return {
        "store_id": item["store_id"], "product_id": item["product_id"],
        "alert_type": alert_type, "severity": severity, "title": title, "message": message,
        "details": details, "dedupe_key": make_key(item["store_id"], item["product_id"], alert_type, suffix),
        "generated_for_date": as_of,
    }


# ------------------------------------------------------------ stock alerts
def _stock_alert(item, as_of, cfg) -> Optional[Dict[str, Any]]:
    stock = item.get("current_stock")
    if stock is None:
        return None
    name, unit = item["product_name"], item.get("unit")
    minl = item.get("minimum_stock_level") or 0
    avg = item.get("avg_daily_sales") or 0
    lead = item.get("lead_time_days")
    days = days_until_stockout(item)
    base = {"current_stock": stock, "minimum_stock_level": minl or None, "avg_daily_sales": avg or None,
            "lead_time_days": lead, "days_until_stockout": None if days is None else round(days, 1), "unit": unit}

    if stock <= 0:
        if avg > 0:
            msg = f"{name} is out of stock. Sales were recorded recently (about {fmt_num(avg, 2)} {unit or ''}/day)."
        elif minl > 0:
            msg = f"{name} is out of stock and has a minimum level set ({fmt_qty(minl, unit)})."
        else:
            return None                      # never stocked, never sold: not worth an alert
        return _alert(item, "CRITICAL_STOCK", "CRITICAL", f"Out of stock: {name}", msg.replace("  ", " "), base, as_of)

    if days is not None and lead is not None and days < lead:
        msg = (f"{name}: {fmt_qty(stock, unit)} lasts about {fmt_days(days)} at the current sales rate, but "
               f"delivery takes {fmt_days(lead)}. Stock is expected to run out about "
               f"{fmt_days(lead - days)} before a new order could arrive.")
        return _alert(item, "CRITICAL_STOCK", "CRITICAL", f"Critical stock: {name}", msg, base, as_of)

    if days is not None and days <= (lead or 0) + cfg.stockout_warning_buffer_days:
        est = as_of + timedelta(days=int(math.floor(days)))
        base["estimated_stockout_date"] = est
        msg = (f"{name}: estimated to run out in about {fmt_days(days)} (around {est}) at the current "
               f"sales rate. This is an estimate from past sales.")
        if lead is not None:
            msg += f" Delivery takes {fmt_days(lead)}."
        return _alert(item, "STOCKOUT_WARNING", "WARNING", f"Stockout expected soon: {name}", msg, base, as_of)

    if minl > 0 and stock <= minl:
        msg = f"{name} is at or below your minimum level: {fmt_qty(stock, unit)} left (minimum {fmt_qty(minl, unit)})."
        return _alert(item, "LOW_STOCK", "WARNING", f"Low stock: {name}", msg, base, as_of)
    return None


# ------------------------------------------------------------ price alert
def _price_alert(item, as_of) -> Optional[Dict[str, Any]]:
    pt = item.get("price_trend")
    if not price_evaluable(pt):
        return None
    t, lo = pt["trend"], pt["latest_observation"]
    direction = t.get("direction")
    if direction not in ("INCREASING", "DECREASING"):
        return None
    word = "rising" if direction == "INCREASING" else "falling"
    msg = (f"Recorded market price of {pt['commodity']} at {lo['market']} is {word}: "
           f"{fmt_num(t['percent_change_over_window'])}% over {t['window_days']} days "
           f"(latest {fmt_num(lo['modal_price'], 2)} {lo['unit']} on {lo['observation_date']}, source: {lo['source']}).")
    fc = pt.get("forecast") or {}
    details = {"commodity": pt["commodity"], "market": lo["market"], "direction": direction,
               "percent_change": t["percent_change_over_window"], "latest_price": lo["modal_price"],
               "unit": lo["unit"], "observation_date": lo["observation_date"], "source": lo["source"]}
    if fc.get("status") == "AVAILABLE":
        msg += (f" Estimated price on {fc['target_date']}: {fmt_num(fc['interval_low'], 2)} to "
                f"{fmt_num(fc['interval_high'], 2)} {fc.get('unit') or ''} ({fc['confidence']} confidence); "
                "this is an estimate, not a confirmed price.")
        details["forecast"] = {k: fc[k] for k in ("target_date", "interval_low", "interval_high", "confidence")}
    msg += " This is a wholesale market price and may differ from your supplier's quote."
    name = item["product_name"]
    title = f"Market price {word}: {name}"
    return _alert(item, PRICE_TYPE, "INFO", title, msg.replace("  ", " "), details, as_of, suffix=direction.lower())


# --------------------------------------------------------- seasonal alerts
def _seasonal_alerts(item, as_of, cfg) -> List[Dict[str, Any]]:
    out = []
    for ev in item.get("seasonal_events") or []:
        ed, pct = ev.get("event_date"), ev.get("expected_change_pct")
        if not isinstance(ed, date) or pct is None or (ev.get("basis_years") or 0) < 1:
            continue                                     # no measured past evidence: no alert
        if not (0 <= (ed - as_of).days <= cfg.seasonal_warning_days) or pct < cfg.seasonal_min_change_pct:
            continue
        event = ev.get("event_name", "Upcoming event")
        msg = (f"{event} is on {ed}. In comparable past periods, sales of {item['product_name']} rose about "
               f"{fmt_num(pct)}% (based on {ev.get('basis_years')} past year(s) of your records). "
               "Consider whether you have enough stock.")
        if ev.get("note"):
            msg += f" Note: {ev['note']}"
        details = {"event_name": event, "event_date": ed, "expected_change_pct": pct, "basis_years": ev.get("basis_years")}
        out.append(_alert(item, SEASONAL_TYPE, "INFO", f"Demand expected to rise: {item['product_name']}",
                          msg, details, as_of, suffix=f"{_slug(event)}-{ed.isoformat()}"))
    return out


# ------------------------------------------------------------------ public
def generate_alerts(items: Iterable[Dict[str, Any]], as_of: Optional[date] = None,
                    config: AlertConfig = DEFAULT_ALERT_CONFIG) -> List[Dict[str, Any]]:
    """Alerts that are true right now, one per dedupe key."""
    as_of = as_of or date.today()
    seen: Set[str] = set()
    alerts: List[Dict[str, Any]] = []
    for item in items:
        for key in ("store_id", "product_id", "product_name"):
            if item.get(key) is None:
                raise ValueError(f"'{key}' is required")
        candidates = [_stock_alert(item, as_of, config), _price_alert(item, as_of)]
        candidates += _seasonal_alerts(item, as_of, config)
        for a in candidates:
            if a and a["dedupe_key"] not in seen:        # same key twice in one request -> keep the first
                seen.add(a["dedupe_key"])
                alerts.append(a)
    return alerts


def reconcile(active_keys: Iterable[str], alerts: List[Dict[str, Any]],
              items: Iterable[Dict[str, Any]]) -> Dict[str, Any]:
    """
    Compare today's alerts with the alerts already active in the database.
    active_keys: dedupe keys of OPEN and ACKNOWLEDGED notifications.
    Returns the alerts to create, the keys to resolve, and the keys left alone.
    An active alert is resolved only if its type was actually evaluated for that
    product in this run: missing or stale price data does not resolve a price alert.
    """
    active = set(active_keys)
    new_by_key = {a["dedupe_key"]: a for a in alerts}
    evaluated: Set[tuple] = set()
    for it in items:
        types = set(STOCK_TYPES)
        if price_evaluable(it.get("price_trend")):
            types.add(PRICE_TYPE)
        if it.get("seasonal_events") is not None:
            types.add(SEASONAL_TYPE)
        evaluated.update((str(it["store_id"]), str(it["product_id"]), t) for t in types)

    to_resolve = []
    for key in active - set(new_by_key):
        parts = key.split(":", 3)
        if len(parts) >= 3 and (parts[0], parts[1], parts[2]) in evaluated:
            to_resolve.append(key)
    return {
        "to_create": [a for k, a in new_by_key.items() if k not in active],
        "to_resolve": sorted(to_resolve),
        "unchanged": sorted(k for k in new_by_key if k in active),
    }
