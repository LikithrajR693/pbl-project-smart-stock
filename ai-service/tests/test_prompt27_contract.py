from dataclasses import dataclass
from datetime import date, timedelta

import numpy as np
import pytest

from app.forecasting.methods import ModelError, to_daily_series
from app.schemas.common import SalesPoint


def test_schema_sales_points_use_day_and_fill_gaps():
    points = [
        SalesPoint(day=date(2026, 6, 1) + timedelta(days=offset), quantity=quantity)
        for offset, quantity in [(0, 3.0), (1, 4.0), (4, 9.0)]
    ]

    start, series, filled = to_daily_series(points)

    assert start == date(2026, 6, 1)
    np.testing.assert_array_equal(series, [3, 4, 0, 0, 9])
    assert filled == 2


def test_legacy_sales_points_with_date_remain_supported():
    @dataclass
    class LegacySalesPoint:
        date: date
        quantity: float

    points = [LegacySalesPoint(date(2026, 6, 1), 2.0)]

    start, series, filled = to_daily_series(points)

    assert start == date(2026, 6, 1)
    np.testing.assert_array_equal(series, [2])
    assert filled == 0


def test_sales_point_without_a_date_field_has_clear_error():
    with pytest.raises(ModelError, match="date-valued"):
        to_daily_series([{"quantity": 2.0}])
