"""FII/DII flows, bulk/block deals, and index valuation bands."""
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).parent.parent))

from app import market_flows


def _nse(value):
    return value


def test_fii_dii_parses_nse_shape(monkeypatch):
    raw = [
        {"category": "DII*", "date": "12-Dec-2026", "buyValue": "5,500.32", "sellValue": "4,900.10", "netValue": "600.22"},
        {"category": "FII/FPI*", "date": "12-Dec-2026", "buyValue": "7,000.00", "sellValue": "8,100.50", "netValue": "-1,100.50"},
    ]
    monkeypatch.setattr(market_flows, "_nse_json", lambda url, timeout=12: raw)
    payload = market_flows.get_fii_dii(force_refresh=True)
    assert payload["source"] == "nse"
    assert payload["rows"][0]["category"] == "FII/FPI*", "equity rows first"
    assert payload["rows"][0]["netCr"] == -1100.5
    assert payload["latestEquity"]["category"].lower().startswith("fii")


def test_fii_dii_honest_empty_when_blocked(monkeypatch):
    monkeypatch.setattr(market_flows, "_nse_json", lambda url, timeout=12: None)
    payload = market_flows.get_fii_dii(force_refresh=True)
    assert payload["source"] == "missing"
    assert payload["rows"] == []
    assert any("did not load" in n for n in payload["notes"])


def test_deals_parse_and_honest_empty(monkeypatch):
    raw = [
        {"date": "12-Dec-2026", "symbol": "RELIANCE", "clientName": "MORGAN STANLEY ASIA",
         "buyQty": "12,34,567", "buyPrice": "1,480.55", "sellQty": "-", "sellPrice": "-"},
    ]
    calls = {"n": 0}

    def fake_fetch(url, timeout=12):
        calls["n"] += 1
        return raw if calls["n"] == 1 else None

    monkeypatch.setattr(market_flows, "_nse_json", fake_fetch)
    payload = market_flows.get_bulk_block_deals(force_refresh=True)
    assert payload["source"] == "nse"
    assert payload["bulk"][0]["symbol"] == "RELIANCE"
    assert payload["bulk"][0]["buyQty"] == 1234567
    assert payload["bulk"][0]["buyPrice"] == 1480.55
    assert payload["bulk"][0]["sellQty"] is None

    monkeypatch.setattr(market_flows, "_nse_json", lambda url, timeout=12: None)
    empty = market_flows.get_bulk_block_deals(force_refresh=True)
    assert empty["source"] == "missing" and empty["bulk"] == [] and empty["block"] == []


def test_valuation_bands_built_from_own_history(monkeypatch, tmp_path):
    history_path = tmp_path / "valuation_history.jsonl"
    monkeypatch.setattr(market_flows, "_VALUATION_HISTORY_PATH", str(history_path))

    # Seed 60 days of honest-looking history for one index.
    import json

    lines = []
    for i in range(60):
        lines.append(json.dumps({
            "index": "NIFTY 50", "date": f"2026-10-{(i % 28) + 1:02d}",
            "pe": 21.0 + (i % 5) * 0.5, "pb": 3.6, "divYield": 1.2,
        }))
    history_path.write_text("\n".join(lines) + "\n", encoding="utf-8")

    raw = {"data": [{"index": "NIFTY 50", "pe": "22.1", "pb": "3.7", "divYield": "1.2"}]}
    monkeypatch.setattr(market_flows, "_nse_json", lambda url, timeout=12: raw)
    payload = market_flows.get_market_valuation(force_refresh=True)
    assert payload["source"] == "nse"
    nifty = payload["indexes"][0]
    assert nifty["pe"] == 22.1
    band = nifty["peBand"]
    assert band["percentile"] is not None, "60 days of history makes the band meaningful"
    assert 0.0 <= band["percentile"] <= 100.0
    assert band["min"] is not None and band["max"] is not None

    # The snapshot was appended so tomorrow's band includes today.
    stored = history_path.read_text(encoding="utf-8").strip().splitlines()
    assert len(stored) == 61
    assert json.loads(stored[-1])["date"] == market_flows.date.today().isoformat()


def test_valuation_short_history_reports_building_band(monkeypatch, tmp_path):
    monkeypatch.setattr(market_flows, "_VALUATION_HISTORY_PATH", str(tmp_path / "none.jsonl"))
    raw = {"data": [{"index": "NIFTY 50", "pe": "22.1", "pb": "3.7"}]}
    monkeypatch.setattr(market_flows, "_nse_json", lambda url, timeout=12: raw)
    payload = market_flows.get_market_valuation(force_refresh=True)
    band = payload["indexes"][0]["peBand"]
    # One stored point (today) → the band exists but no percentile claim.
    assert band["percentile"] is None, "no invented percentiles without history"
    assert band["min"] == band["max"] == 22.1


def test_delivery_boards_rank_and_go_honest(monkeypatch):
    csv_text = (
        "SYMBOL,SERIES,OPEN,HIGH,LOW,CLOSE,LAST,PREVCLOSE,TOTTRDQTY,TOTTRDVAL,TIMESTAMP,TOTALTRADES,ISIN,DELIV_QTY,DELIV_PER\n"
        "RELIANCE,EQ,100,110,99,108,108,100,500000,50000000,12-DEC-2026,10000,INE002A01018,400000,80.0\n"
        "TCS,EQ,100,110,99,109,109,100,500000,50000000,12-DEC-2026,10000,INE467A01029,50000,10.0\n"
    )
    class FakeResp:
        status_code = 200
        text = csv_text

    class FakeSession:
        headers = {}

        def get(self, url, timeout=15):
            return FakeResp()

    import app.market_flows as mf

    monkeypatch.setattr("requests.Session", lambda: FakeSession())
    payload = mf.get_delivery_scans(force_refresh=True)
    assert payload["source"] == "nse"
    assert [r["symbol"] for r in payload["highDelivery"]] == ["RELIANCE"]
    assert payload["highDelivery"][0]["deliveryPct"] == 80.0
    assert [r["symbol"] for r in payload["lowDelivery"]] == ["TCS"]
    assert any("yesterday" in n.lower() or "previous trading" in n.lower() for n in payload["notes"])

    # Blocked archives → honest empty state
    import requests as requests_mod

    class Boom:
        def get(self, *a, **k):
            raise RuntimeError("blocked")

    monkeypatch.setattr(requests_mod, "Session", lambda: Boom())
    empty = mf.get_delivery_scans(force_refresh=True)
    assert empty["source"] == "missing" and empty["highDelivery"] == []
    assert any("did not load" in n for n in empty["notes"])


def test_valuation_honest_empty_when_blocked(monkeypatch):
    monkeypatch.setattr(market_flows, "_nse_json", lambda url, timeout=12: None)
    payload = market_flows.get_market_valuation(force_refresh=True)
    assert payload["source"] == "missing" and payload["indexes"] == []
    assert any("did not load" in n for n in payload["notes"])