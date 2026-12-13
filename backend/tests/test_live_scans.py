"""Live scans, F&O OI scans, and the paper F&O track record."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent))

import pytest

import pytest
from fastapi.testclient import TestClient

from app import live_scans


@pytest.fixture(scope="module")
def client():
    from app import app

    return TestClient(app)


def _quote(symbol, last, **extra):
    base = {
        "symbol": symbol,
        "last": last,
        "pctChange": extra.pop("pctChange", 0.0),
        "high": extra.pop("high", last),
        "low": extra.pop("low", last),
        "volume": extra.pop("volume", 0),
        "avgVolume": extra.pop("avgVolume", 0),
        "fiftyTwoWeekHigh": extra.pop("fiftyTwoWeekHigh", None),
        "fiftyTwoWeekLow": extra.pop("fiftyTwoWeekLow", None),
    }
    base.update(extra)
    return base


def test_quote_scan_modes_match_expected_symbols(monkeypatch):
    quotes = [
        _quote("FRESH52H", 250.0, fiftyTwoWeekHigh=250.5, pctChange=1.2),           # at 52w high
        _quote("NEAR52H", 245.0, fiftyTwoWeekHigh=250.0),                            # within 2.5%
        _quote("FAR52H", 200.0, fiftyTwoWeekHigh=250.0),                             # not near
        _quote("DROPPED", 90.0, fiftyTwoWeekHigh=100.0),                             # -10% from high
        _quote("RECOVER", 110.0, fiftyTwoWeekLow=100.0),                             # +10% from low
        _quote("LOUD", 100.0, volume=900_000, avgVolume=300_000),                    # 3× volume
        _quote("QUIET", 100.0, volume=100, avgVolume=300_000),                       # quiet
        _quote("SPARK", 105.0, pctChange=6.0),                                       # big mover up
        _quote("SINK", 95.0, pctChange=-6.0),                                        # big mover down
        _quote("CALM", 100.0, pctChange=0.4),                                        # nothing
    ]
    monkeypatch.setattr(live_scans, "_quote_rows", lambda: (quotes, len(quotes)))
    # Never consult the network for names in this test.
    monkeypatch.setattr(live_scans, "_name_for", lambda s: "")

    def symbols_for(mode):
        return [r["symbol"] for r in live_scans._build_quote_scan(mode, 50, True)["rows"]]

    assert "FRESH52H" in symbols_for("at_52w_high")
    assert "NEAR52H" in symbols_for("near_52w_high")
    assert "FAR52H" not in symbols_for("near_52w_high")
    assert "DROPPED" in symbols_for("fall_from_52w_high")
    assert "RECOVER" in symbols_for("rise_from_52w_low")
    assert "LOUD" in symbols_for("unusual_volume")
    assert "QUIET" not in symbols_for("unusual_volume")
    assert "SPARK" in symbols_for("big_mover_up")
    assert "SINK" in symbols_for("big_mover_down")
    assert "CALM" not in symbols_for("big_mover_up") and "CALM" not in symbols_for("big_mover_down")


def test_day_high_and_low_scan(monkeypatch):
    quotes = [
        _quote("TOP", 100.0, high=100.1, low=90.0),
        _quote("BOTTOM", 90.0, high=100.0, low=90.05),
        _quote("MID", 95.0, high=100.0, low=90.0),
    ]
    monkeypatch.setattr(live_scans, "_quote_rows", lambda: (quotes, 3))
    monkeypatch.setattr(live_scans, "_name_for", lambda s: "")
    top = live_scans._build_quote_scan("day_high", 50, True)["rows"]
    bottom = live_scans._build_quote_scan("day_low", 50, True)["rows"]
    assert "TOP" in [r["symbol"] for r in top]
    assert "BOTTOM" in [r["symbol"] for r in bottom]
    assert "MID" not in [r["symbol"] for r in top] and "MID" not in [r["symbol"] for r in bottom]


def test_pivot_breakout_uses_previous_session(monkeypatch):
    universe = ["BREAKOUT", "BREAKDOWN", "RANGE"]
    monkeypatch.setattr("app.market_scanner.NIFTY50_UNIVERSE", tuple(universe), raising=False)

    def fake_ohlc(symbol):
        # Prev session H=110 L=100 C=105 → P=105, R1=110, S1=100
        return (110.0, 100.0, 105.0)

    monkeypatch.setattr(live_scans, "_prev_day_ohlc", fake_ohlc)
    quotes = [
        _quote("BREAKOUT", 111.5),   # above R1
        _quote("BREAKDOWN", 99.0),   # below S1
        _quote("RANGE", 105.0),      # inside
    ]
    monkeypatch.setattr(live_scans, "_quote_rows", lambda: (quotes, 3))
    monkeypatch.setattr(live_scans, "_name_for", lambda s: "")

    ups = live_scans._build_pivot_scan("pivot_breakout", 50, True)["rows"]
    downs = live_scans._build_pivot_scan("pivot_breakdown", 50, True)["rows"]
    assert "BREAKOUT" in [r["symbol"] for r in ups]
    assert "BREAKDOWN" in [r["symbol"] for r in downs]
    assert "RANGE" not in [r["symbol"] for r in ups] and "RANGE" not in [r["symbol"] for r in downs]


def test_invalid_scan_mode_rejected():
    with pytest.raises(ValueError):
        live_scans.get_live_scans("made_up_mode")


def _fut_board(symbol, last, pct, oi, oi_change, source="nse"):
    return {
        "symbol": symbol,
        "source": source,
        "contracts": [
            {
                "contractSymbol": f"{symbol}26DECFUT",
                "expiry": "2026-12-29",
                "last": last,
                "pctChange": pct,
                "oi": oi,
                "oiChange": oi_change,
                "basis": last - 100.0,
            }
        ],
    }


def test_fo_scan_buildup_quadrants(monkeypatch):
    def fake_fetch(symbol):
        return {
            "NIFTY": _fut_board("NIFTY", 26000, 0.4, 150_000, 5_000),      # long build-up
            "BANKNIFTY": _fut_board("BANKNIFTY", 58000, -0.5, 90_000, 4_000),   # short build-up
            "RELIANCE": _fut_board("RELIANCE", 1500, 0.6, 40_000, -2_000),      # short covering
            "TCS": _fut_board("TCS", 3400, -0.4, 30_000, -1_000),               # long unwinding
            "INFY": {"symbol": "INFY", "source": "missing", "contracts": []},   # blocked
        }.get(symbol)

    import app.derivatives_data as dd

    monkeypatch.setattr(dd, "fetch_nse_futures_contracts", fake_fetch)
    monkeypatch.setattr(
        dd,
        "fetch_nse_option_chain",
        lambda symbol, expiry: {"contracts": [{}], "pcr": 1.35, "source": "nse"},
    )
    pack = live_scans.get_fo_scan_pack(force_refresh=True)
    by_symbol = {r["symbol"]: r for r in pack["indices"] + pack["stocks"]}
    assert by_symbol["NIFTY"]["buildUp"] == "long_buildup"
    assert by_symbol["BANKNIFTY"]["buildUp"] == "short_buildup"
    assert by_symbol["RELIANCE"]["buildUp"] == "short_covering"
    assert by_symbol["TCS"]["buildUp"] == "long_unwinding"
    assert "INFY" not in by_symbol, "blocked names must be absent, not fabricated"
    assert by_symbol["NIFTY"]["contractSymbol"] == "NIFTY26DECFUT"
    nifty_pcr = next(p for p in pack["pcr"] if p["symbol"] == "NIFTY")
    assert nifty_pcr["pcr"] == 1.35 and "bullish" in nifty_pcr["label"].lower()


# ----------------------------- fo_performance -----------------------------

from app import fo_performance as fp


def _order(symbol, side, qty, price, day, hour=10):
    from datetime import datetime, timezone

    return {
        "symbol": symbol,
        "side": side,
        "qty": qty,
        "price": price,
        "ts": datetime(2026, 12, day, hour, tzinfo=timezone.utc),
    }


def test_is_fno_symbol_covers_exchange_and_legacy_forms():
    assert fp.is_fno_symbol("RELIANCE26JAN1600CE")
    assert fp.is_fno_symbol("NIFTY26D1524500CE")
    assert fp.is_fno_symbol("NIFTY26DECFUT")
    assert fp.is_fno_symbol("NIFTY24SEPCE25000")   # legacy day-stamped
    assert fp.is_fno_symbol("NIFTY09OCTFUT")
    assert fp.is_fno_symbol("INFY-24NOV26-FUT")    # old board form
    assert not fp.is_fno_symbol("RELIANCE")
    assert not fp.is_fno_symbol("NIFTYBEES")


def test_fifo_round_trips_long_and_short():
    orders = [
        _order("NIFTY26DECFUT", "BUY", 65, 26000, 1),     # open long
        _order("NIFTY26DECFUT", "SELL", 65, 26200, 2),    # close long: +13000
        _order("NIFTY26DECFUT", "SELL", 65, 26100, 3),    # open short
        _order("NIFTY26DECFUT", "BUY", 65, 26000, 4),     # close short: +6500
    ]
    trades = fp._fifo_round_trips(orders)
    assert len(trades) == 2
    assert trades[0]["direction"] == "LONG" and trades[0]["pnl"] == 13000.0
    assert trades[1]["direction"] == "SHORT" and trades[1]["pnl"] == 6500.0


def test_fifo_partial_closes():
    orders = [
        _order("RELIANCE26DEC1600CE", "BUY", 500, 40.0, 1),
        _order("RELIANCE26DEC1600CE", "SELL", 200, 44.0, 2),   # +800
        _order("RELIANCE26DEC1600CE", "SELL", 100, 38.0, 3),   # -200
    ]
    trades = fp._fifo_round_trips(orders)
    assert len(trades) == 2
    assert trades[0]["pnl"] == 800.0 and trades[1]["pnl"] == -200.0


def test_build_fo_performance_metrics(monkeypatch):
    orders = [
        _order("NIFTY26DECFUT", "BUY", 65, 26000, 1),
        _order("NIFTY26DECFUT", "SELL", 65, 26200, 2),   # +13_000 win
        _order("TCS27JANFUT", "SELL", 225, 3400, 3),
        _order("TCS27JANFUT", "BUY", 225, 3450, 4),      # -11_250 loss
    ]
    monkeypatch.setattr(fp, "_fo_orders", lambda db, user_id: orders)
    payload = fp.build_fo_performance(db=None, user_id=1)
    assert payload["trades"] == 2
    assert payload["wins"] == 1 and payload["losses"] == 1
    assert payload["winRatePct"] == 50.0
    assert payload["realized"] == 1750.0
    assert payload["avgWin"] == 13000.0 and payload["avgLoss"] == -11250.0
    assert payload["maxDrawdown"] <= 0.0
    assert len(payload["curve"]) == 2
    assert payload["curve"][-1]["cumulative"] == 1750.0
    assert payload["openPositions"] == 0
    assert any("30+ closed trades" in n or "round trips" in n for n in payload["notes"])


def test_build_fo_performance_empty_state(monkeypatch):
    monkeypatch.setattr(fp, "_fo_orders", lambda db, user_id: [])
    payload = fp.build_fo_performance(db=None, user_id=1)
    assert payload["trades"] == 0
    assert any("No closed paper" in n for n in payload["notes"])


def test_live_scan_endpoints_shape(client, monkeypatch):
    # Patch the data source, not the route, so the invalid-mode 400 path stays real.
    monkeypatch.setattr(
        live_scans,
        "_quote_rows",
        lambda: (
            [
                {
                    "symbol": "LOUD",
                    "last": 100.0,
                    "pctChange": 1.0,
                    "high": 100.0,
                    "low": 100.0,
                    "volume": 900_000,
                    "avgVolume": 300_000,
                    "fiftyTwoWeekHigh": None,
                    "fiftyTwoWeekLow": None,
                }
            ],
            1,
        ),
    )
    monkeypatch.setattr(live_scans, "_name_for", lambda s: "Loud Industries")

    resp = client.get("/market/scanner/live", params={"mode": "unusual_volume"})
    assert resp.status_code == 200
    body = resp.json()
    assert body["rows"][0]["symbol"] == "LOUD"
    assert body["label"]
    assert body["education"], "every scan teaches what it means"

    bad = client.get("/market/scanner/live", params={"mode": "nonsense"})
    assert bad.status_code == 400


def test_intraday_open_and_gap_scans(monkeypatch):
    quotes = [
        _quote("OPENHI", 100.0, open=99.9, high=99.95, low=95.0),            # opened at high
        _quote("OPENLO", 96.0, open=95.05, high=100.0, low=95.0),            # opened at low
        _quote("RECOVER", 100.5, open=100.0, high=101.0, low=97.0),          # dipped 3%, back above open
        _quote("FADED", 99.0, open=100.0, high=102.5, low=98.5),             # rose 2.5%, fell below open
        _quote("GAPUP", 103.0, open=102.0, high=104.0, low=101.5, previousClose=100.0),  # +2% gap, holding
        _quote("GAPDN", 97.0, open=98.0, high=99.0, low=96.5, previousClose=100.0),      # -2% gap, bleeding
        _quote("NOCUE", 100.0, open=100.0, high=101.0, low=99.0, previousClose=100.0),   # quiet
    ]
    monkeypatch.setattr(live_scans, "_quote_rows", lambda: (quotes, 7))
    monkeypatch.setattr(live_scans, "_name_for", lambda s: "")

    def syms(mode):
        return [r["symbol"] for r in live_scans._build_quote_scan(mode, 50, True)["rows"]]

    assert "OPENHI" in syms("open_at_high")
    assert "OPENLO" in syms("open_at_low")
    assert "RECOVER" in syms("intraday_recovery")
    assert "FADED" in syms("intraday_fall_from_open")
    assert "GAPUP" in syms("gap_up_holding")
    assert "GAPDN" in syms("gap_down_holding")
    for mode in ("open_at_high", "open_at_low", "intraday_recovery", "intraday_fall_from_open",
                 "gap_up_holding", "gap_down_holding"):
        assert "NOCUE" not in syms(mode), f"quiet quote must not fire {mode}"


def test_candlestick_detector_matches_textbook_cases():
    def bar(o, h, l, c):
        return {"open": o, "high": h, "low": l, "close": c}

    filler = bar(116, 117, 114, 115)
    # Bullish engulfing after a dip: red 110→105 then green 104→112
    hits = live_scans._candlestick_hits([
        filler, bar(115, 116, 111, 112), bar(110, 111, 104, 105), bar(104, 112.5, 103.5, 112),
    ])
    patterns = [h["pattern"] for h in hits]
    assert "bullish_engulfing" in patterns

    # Hammer after a fall: small body near top, long lower wick
    hits = live_scans._candlestick_hits([
        filler, bar(120, 121, 118, 118.5), bar(118, 118.5, 110, 112), bar(112, 113, 104, 112.5),
    ])
    patterns = [h["pattern"] for h in hits]
    assert "hammer" in patterns

    # Three white soldiers: strong green bars, small wicks, closes stepping up
    hits = live_scans._candlestick_hits([
        filler, bar(100, 100.8, 99.9, 100.6), bar(100.7, 101.7, 100.6, 101.5), bar(101.6, 103.0, 101.5, 102.9),
    ])
    patterns = [h["pattern"] for h in hits]
    assert "three_white_soldiers" in patterns

    # Doji: open ≈ close
    hits = live_scans._candlestick_hits([
        filler, bar(100, 102, 99, 100.5), bar(101, 103, 100, 102), bar(101.5, 103.5, 99.5, 101.6),
    ])
    patterns = [h["pattern"] for h in hits]
    assert "doji" in patterns

    # Quiet mid-range bars: no directional pattern
    quiet = live_scans._candlestick_hits([
        filler, bar(100, 100.4, 99.8, 100.1), bar(100.1, 100.5, 99.9, 100.2), bar(100.2, 100.6, 100.0, 100.3),
    ])
    assert all(h["pattern"] in {"doji"} for h in quiet)


def test_fo_scan_endpoint_shape(client, monkeypatch):
    monkeypatch.setattr(
        "app.routes.get_fo_scan_pack",
        lambda force: {
            "generatedAt": "2026-12-13T00:00:00Z",
            "indices": [],
            "stocks": [],
            "pcr": [],
            "cached": False,
            "notes": ["empty"],
            "education": [],
        },
    )
    resp = client.get("/market/scanner/fo")
    assert resp.status_code == 200
    assert resp.json()["notes"] == ["empty"]