"""Seasonal and festival demand analysis.

Pure Python (standard library only). The AI service is read-only.

Principles
----------
* No festival dates or seasonal patterns are built in. The owner configures
  events (explicit dates per year, or a fixed yearly date range for seasons).
* Patterns are learned ONLY from the store's own sales in past occurrences.
  If an occurrence is not covered by history, it is skipped, never guessed.
* Uplift for one past occurrence = average daily sales in the event window
  (lead-in days before the event + event days) divided by average daily sales
  in the baseline window (baseline_days immediately before the event window).
* Days missing from the sales history between its first day and the last
  complete day (as_of - 1) are treated as zero sales.
* The estimate for an upcoming event is the MEDIAN uplift of past occurrences.
  The reported range is the min-max of observed uplifts, not a statistical
  confidence interval. Evidence is never rated above "moderate".
"""
from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date, timedelta
from statistics import median


@dataclass
class RecurringRule:
    start_month: int
    start_day: int
    end_month: int
    end_day: int


@dataclass
class EventSpec:
    name: str
    kind: str  # "festival" | "season"
    occurrences: list[tuple[date, date]] = field(default_factory=list)
    recurring: RecurringRule | None = None
    lead_in_days: int | None = None
    product_ids: list[int] | None = None


@dataclass
class ProductSales:
    product_id: int
    name: str
    unit: str
    daily: dict[date, float]  # only days with recorded sales; gaps = zero sales


@dataclass
class SeasonalConfig:
    lead_in_days: int = 7
    baseline_days: int = 28
    change_threshold_pct: float = 15.0
    min_baseline_units: float = 5.0
    lookahead_days: int = 60


@dataclass
class Observation:
    event_start: date
    event_end: date
    baseline_daily_avg: float
    event_daily_avg: float
    ratio: float


@dataclass
class ProductSeasonalResult:
    product_id: int
    name: str
    unit: str
    status: str  # INCREASING | DECREASING | NO_CLEAR_CHANGE | INSUFFICIENT_DATA
    estimated_demand_change_pct: float | None
    observed_change_range_pct: list[float] | None
    occurrences_used: int
    evidence_level: str  # none | very_limited | limited | moderate
    base_daily_average: float | None
    expected_daily_demand_during_event: float | None
    observations: list[Observation]
    explanation: list[str]
    warnings: list[str]


@dataclass
class EventResult:
    name: str
    kind: str
    start: date
    end: date
    lead_in_start: date
    days_until_start: int
    phase: str  # "upcoming" | "in_progress"
    past_occurrences_in_history: int
    products: list[ProductSeasonalResult]
    warnings: list[str]


@dataclass
class _Occ:
    start: date
    end: date
    win_start: date


def _safe_date(y: int, m: int, d: int) -> date:
    try:
        return date(y, m, d)
    except ValueError:  # 29 Feb in a non-leap year
        return date(y, m, 28)


def _resolve(spec: EventSpec, lead: int, y0: int, y1: int) -> list[_Occ]:
    pairs: list[tuple[date, date]] = []
    if spec.recurring is not None:
        r = spec.recurring
        for y in range(y0, y1 + 1):
            s = _safe_date(y, r.start_month, r.start_day)
            ey = y if (r.end_month, r.end_day) >= (r.start_month, r.start_day) else y + 1
            pairs.append((s, _safe_date(ey, r.end_month, r.end_day)))
    else:
        pairs = list(spec.occurrences)
    return sorted((_Occ(s, e, s - timedelta(days=lead)) for s, e in pairs), key=lambda o: o.start)


def _avg(daily: dict[date, float], a: date, b: date) -> float:
    n = (b - a).days + 1
    return sum(daily.get(a + timedelta(days=i), 0.0) for i in range(n)) / n


def _r(x: float, nd: int = 2) -> float:
    return round(x, nd)


def analyze(events: list[EventSpec], products: list[ProductSales], as_of: date,
            cfg: SeasonalConfig) -> list[EventResult]:
    history_end = as_of - timedelta(days=1)
    firsts = {p.product_id: min(p.daily) for p in products if p.daily}
    y0 = (min(firsts.values()).year - 1) if firsts else as_of.year - 1
    y1 = as_of.year + 1

    resolved: list[list[_Occ]] = []
    for spec in events:
        lead = spec.lead_in_days if spec.lead_in_days is not None else cfg.lead_in_days
        resolved.append(_resolve(spec, lead, y0, y1))
    all_windows = [(i, j, o.win_start, o.end) for i, occs in enumerate(resolved) for j, o in enumerate(occs)]

    results: list[EventResult] = []
    for i, spec in enumerate(events):
        occs = resolved[i]
        past = [(j, o) for j, o in enumerate(occs) if o.end <= history_end]
        upcoming = [o for o in occs if o.end >= as_of and o.win_start <= as_of + timedelta(days=cfg.lookahead_days)]
        ev_warnings: list[str] = []
        if not upcoming:
            continue

        # Baseline windows of past occurrences must not overlap any other event window.
        usable: list[tuple[_Occ, date, date]] = []
        overlap_skipped = 0
        for j, o in past:
            b_end = o.win_start - timedelta(days=1)
            b_start = b_end - timedelta(days=cfg.baseline_days - 1)
            clash = any(not (a == i and b == j) and ws <= b_end and we >= b_start
                        for a, b, ws, we in all_windows)
            if clash:
                overlap_skipped += 1
            else:
                usable.append((o, b_start, b_end))
        if overlap_skipped:
            ev_warnings.append(f"{overlap_skipped} past occurrence(s) skipped because their baseline period "
                               f"overlaps another configured event.")
        if not past:
            ev_warnings.append("No past occurrence of this event falls inside the sales history period.")

        for occ in upcoming:
            prod_results: list[ProductSeasonalResult] = []
            for p in products:
                if spec.product_ids is not None and p.product_id not in spec.product_ids:
                    continue
                prod_results.append(_analyze_product(p, firsts.get(p.product_id), usable, occ,
                                                     history_end, cfg))
            order = {"INCREASING": 0, "DECREASING": 1, "NO_CLEAR_CHANGE": 2, "INSUFFICIENT_DATA": 3}
            prod_results.sort(key=lambda r: (order[r.status], -(r.estimated_demand_change_pct or 0)))
            results.append(EventResult(
                name=spec.name, kind=spec.kind, start=occ.start, end=occ.end, lead_in_start=occ.win_start,
                days_until_start=(occ.start - as_of).days,
                phase="in_progress" if occ.win_start <= as_of else "upcoming",
                past_occurrences_in_history=len(past), products=prod_results, warnings=list(ev_warnings)))
    results.sort(key=lambda r: r.start)
    return results


def _analyze_product(p: ProductSales, first_day: date | None, usable: list[tuple[_Occ, date, date]],
                     upcoming: _Occ, history_end: date, cfg: SeasonalConfig) -> ProductSeasonalResult:
    obs: list[Observation] = []
    skipped_cover = skipped_volume = 0
    for o, b_start, b_end in usable:
        if first_day is None or b_start < first_day:
            skipped_cover += 1
            continue
        base = _avg(p.daily, b_start, b_end)
        if base * cfg.baseline_days < cfg.min_baseline_units:
            skipped_volume += 1
            continue
        ev = _avg(p.daily, o.win_start, o.end)
        obs.append(Observation(o.start, o.end, _r(base, 3), _r(ev, 3), _r(ev / base, 3)))

    warnings: list[str] = []
    if skipped_cover:
        warnings.append(f"{skipped_cover} past occurrence(s) skipped: product history does not cover their baseline period.")
    if skipped_volume:
        warnings.append(f"{skipped_volume} past occurrence(s) skipped: baseline sales too low to compare "
                        f"(under {cfg.min_baseline_units:g} units in {cfg.baseline_days} days).")

    if not obs:
        return ProductSeasonalResult(
            p.product_id, p.name, p.unit, "INSUFFICIENT_DATA", None, None, 0, "none", None, None, [],
            ["No comparable past occurrence with enough sales history exists, so no seasonal change is estimated."],
            warnings)

    ratios = [o.ratio for o in obs]
    med = median(ratios)
    change = (med - 1) * 100
    thr = cfg.change_threshold_pct
    status = "INCREASING" if change >= thr else "DECREASING" if change <= -thr else "NO_CLEAR_CHANGE"
    consistent = all(r > 1 for r in ratios) or all(r < 1 for r in ratios)
    n = len(obs)
    evidence = "very_limited" if n == 1 else "limited" if (n == 2 or not consistent) else "moderate"

    base_end = min(history_end, upcoming.win_start - timedelta(days=1))
    base_start = base_end - timedelta(days=cfg.baseline_days - 1)
    base_avg = None
    expected = None
    if first_day is not None and first_day <= base_start:
        base_avg = _avg(p.daily, base_start, base_end)
    elif first_day is not None and (base_end - first_day).days + 1 >= 14:
        base_avg = _avg(p.daily, first_day, base_end)
    else:
        warnings.append("Less than 14 days of recent history, so expected daily demand is not calculated.")
    if base_avg is not None:
        expected = _r(base_avg * med, 3)

    expl = [
        f"In {n} past occurrence(s) with usable data, average daily sales during the event window "
        f"(lead-in plus event days) were a median of {med:.2f}x the sales rate in the {cfg.baseline_days} days "
        f"before it (observed range {min(ratios):.2f}x to {max(ratios):.2f}x).",
        f"Estimated change for the upcoming event: {change:+.0f}% ({status.replace('_', ' ').lower()}; "
        f"threshold is +/-{thr:g}%).",
        f"Evidence is {evidence.replace('_', ' ')}: it rests on {n} past occurrence(s) of this store's own sales. "
        f"The range is the observed spread, not a statistical confidence interval.",
    ]
    if not consistent:
        expl.append("Past occurrences disagree on the direction of the change, so treat this estimate with caution.")

    return ProductSeasonalResult(
        p.product_id, p.name, p.unit, status, _r(change, 1),
        [_r((min(ratios) - 1) * 100, 1), _r((max(ratios) - 1) * 100, 1)], n, evidence,
        None if base_avg is None else _r(base_avg, 3), expected, obs, expl, warnings)
