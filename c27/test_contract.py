"""Contract test: the API schema's SalesPoint (field `day`) must be accepted by the forecasting module."""
from dataclasses import dataclass
from datetime import date, timedelta
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ai-service"))

from app.forecasting.methods import to_daily_series
@dataclass
class SalesPoint:          # mirrors ai-service/app/schemas/common.py::SalesPoint (day, quantity)
    day: date
    quantity: float
pts = [SalesPoint(date(2026, 6, 1) + timedelta(days=d), q) for d, q in [(0, 3.0), (1, 4.0), (4, 9.0)]]
try:
    s, y, filled = to_daily_series(pts)
    assert s == date(2026, 6, 1) and list(y) == [3, 4, 0, 0, 9] and filled == 2
    print("PASS  schema-shaped points (field `day`) accepted by to_daily_series")
except Exception as e:
    print(f"FAIL  schema-shaped points (field `day`) -> {type(e).__name__}: {e}")
