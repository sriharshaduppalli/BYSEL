import sys
from datetime import date, timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent))

import pytest

from app.fo_contracts import monthly_expiry, nse_option_symbol
from app.routes.trading import paper_future_symbol, paper_option_symbol


def _next_non_monthly_tuesday(from_day: date | None = None) -> date:
    """Pick a future NIFTY weekly Tuesday that is not that month's last Tuesday."""
    d = (from_day or date.today()) + timedelta(days=1)
    while True:
        while d.weekday() != 1:  # Tuesday
            d += timedelta(days=1)
        if d != monthly_expiry(d.year, d.month):
            return d
        d += timedelta(days=7)


def test_paper_option_symbol_is_exchange_tradingsymbol():
    # Fixed far-future monthlies so the past-expiry guard never flakes CI.
    assert paper_option_symbol("RELIANCE", "2027-12-28", 1600, "CALL") == "RELIANCE27DEC1600CE"
    assert paper_option_symbol("banknifty", "2028-01-25", 52000.4, "PUT") == "BANKNIFTY28JAN52000PE"
    assert paper_option_symbol("NIFTY", "2027-12-28", 24500, "PUT") == "NIFTY27DEC24500PE"


def test_nifty_weekly_uses_exchange_week_code():
    expiry = _next_non_monthly_tuesday()
    expected = nse_option_symbol("NIFTY", expiry, 24500, "CALL")
    assert paper_option_symbol("NIFTY", expiry.isoformat(), 24500, "CALL") == expected
    # Weekly form embeds month-code + day, not JAN/FEB/…
    assert not any(m in expected for m in ("JAN", "FEB", "MAR", "APR", "MAY", "JUN",
                                          "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"))


def test_paper_future_symbol_is_year_and_month():
    assert paper_future_symbol("NIFTY", "2027-12-28") == "NIFTY27DECFUT"
    assert paper_future_symbol("reliance", "2028-01-25") == "RELIANCE28JANFUT"


def test_paper_option_symbol_rejects_bad_inputs():
    with pytest.raises(ValueError):
        paper_option_symbol("NIFTY", "09-10-2026", 22500, "CALL")
    with pytest.raises(ValueError):
        paper_option_symbol("NIFTY", "2027-01-26", 22500, "FUT")
    with pytest.raises(ValueError):
        paper_option_symbol("NIFTY", "2020-01-28", 22500, "CALL")
