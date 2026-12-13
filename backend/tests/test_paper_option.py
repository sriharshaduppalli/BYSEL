import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent))

import pytest

from app.routes.trading import paper_future_symbol, paper_option_symbol


def test_paper_option_symbol_is_exchange_tradingsymbol():
    # 29 Dec 2026 and 26 Jan 2027 are the monthly expiries (last Tuesday).
    assert paper_option_symbol("RELIANCE", "2026-12-29", 1600, "CALL") == "RELIANCE26DEC1600CE"
    assert paper_option_symbol("banknifty", "2027-01-26", 52000.4, "PUT") == "BANKNIFTY27JAN52000PE"
    assert paper_option_symbol("NIFTY", "2026-12-29", 24500, "PUT") == "NIFTY26DEC24500PE"


def test_nifty_weekly_uses_exchange_week_code():
    # 15 Dec 2026 is a Tuesday, and not the month's last Tuesday (29 Dec).
    assert paper_option_symbol("NIFTY", "2026-12-15", 24500, "CALL") == "NIFTY26D1524500CE"


def test_paper_future_symbol_is_year_and_month():
    assert paper_future_symbol("NIFTY", "2026-12-29") == "NIFTY26DECFUT"
    assert paper_future_symbol("reliance", "2027-01-26") == "RELIANCE27JANFUT"


def test_paper_option_symbol_rejects_bad_inputs():
    with pytest.raises(ValueError):
        paper_option_symbol("NIFTY", "09-10-2026", 22500, "CALL")
    with pytest.raises(ValueError):
        paper_option_symbol("NIFTY", "2027-01-26", 22500, "FUT")
    with pytest.raises(ValueError):
        paper_option_symbol("NIFTY", "2020-01-28", 22500, "CALL")
