"""Custom market screens: filter DSL, starter screens, persistence contract."""
import sys
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).parent.parent))

from app import custom_screens


@pytest.fixture(scope="module")
def client():
    from app import app

    return TestClient(app)


def _quote(symbol, last, **extra):
    base = {
        "symbol": symbol,
        "last": last,
        "pctChange": extra.pop("pctChange", 0.0),
        "volume": extra.pop("volume", 0),
        "avgVolume": extra.pop("avgVolume", 0),
        "open": extra.pop("open", last),
        "high": extra.pop("high", last),
        "low": extra.pop("low", last),
        "previousClose": extra.pop("previousClose", last),
    }
    base.update(extra)
    return base


def _patch_snapshot(monkeypatch, quotes):
    monkeypatch.setattr(custom_screens, "run_custom_screen", custom_screens.run_custom_screen)
    monkeypatch.setattr("app.live_scans._quote_rows", lambda: (quotes, len(quotes)))
    monkeypatch.setattr("app.market_scanner.persist_daily_score_snapshots", lambda rows: None)
    # Keep QM/NSE-quality overlays off so the fixture metrics decide outcomes.
    import app.market_scanner as ms

    monkeypatch.setattr(
        ms,
        "build_scanner_payload",
        lambda quotes, mode="long_term", limit=100, universe_size=0: _simple_payload(quotes),
    )


def _simple_payload(quotes):
    rows = []
    for q in quotes:
        rows.append(
            {
                "symbol": q["symbol"],
                "name": "",
                "last": q["last"],
                "pctChange": q.get("pctChange", 0.0),
                "byselScore": q.get("byselScore", 50),
                "overall": 50,
                "metrics": {
                    "pe": q.get("pe"),
                    "roe": q.get("roe"),
                    "dividendYield": q.get("dividendYield"),
                    "volumeRatio": q.get("volumeRatio"),
                    "rsi": q.get("rsi"),
                },
            }
        )
    return {"rows": rows, "qmRegime": None}


def test_filter_ops_and_missing_data_exclusion(monkeypatch):
    quotes = [
        _quote("CHEAPQ", 100.0, pe=12.0, roe=18.0, byselScore=80),
        _quote("PRICY", 200.0, pe=60.0, roe=18.0, byselScore=60),
        _quote("NOPE", 100.0, pe=None, roe=18.0, byselScore=70),  # pe missing
    ]
    _patch_snapshot(monkeypatch, quotes)
    payload = custom_screens.run_custom_screen(
        [{"field": "pe", "op": "gt", "value": 0}, {"field": "pe", "op": "lt", "value": 25}],
        force_refresh=True,
    )
    symbols = [r["symbol"] for r in payload["rows"]]
    assert symbols == ["CHEAPQ"], "only cheap+profitable passes"
    assert payload["excludedMissingData"] == 1, "missing PE is excluded and counted"
    assert any("cannot be satisfied" in n for n in payload["notes"])


def test_between_and_sort(monkeypatch):
    quotes = [
        _quote("A", 100.0, roe=10.0, byselScore=55),
        _quote("B", 100.0, roe=20.0, byselScore=85),
        _quote("C", 100.0, roe=22.0, byselScore=70),
    ]
    _patch_snapshot(monkeypatch, quotes)
    payload = custom_screens.run_custom_screen(
        [{"field": "roe", "op": "between", "value": 15, "value2": 25}],
        sort_field="byselScore", sort_dir="desc", force_refresh=True,
    )
    symbols = [r["symbol"] for r in payload["rows"]]
    assert symbols == ["B", "C"], "both inside the band, ranked by score"
    assert payload["matched"] == 2


def test_unknown_field_rejected():
    with pytest.raises(ValueError):
        custom_screens.run_custom_screen([{"field": "moonPhase", "op": "gt", "value": 1}], force_refresh=True)


def test_starter_screens_are_well_formed():
    assert len(custom_screens.STARTER_SCREENS) >= 10
    for screen in custom_screens.STARTER_SCREENS:
        filters = screen["definition"]["filters"]
        assert filters, f"{screen['name']} has no filters"
        for f in filters:
            assert f["field"] in custom_screens._FILTERABLE_FIELDS, f"{screen['name']}: bad field {f['field']}"
            assert f["op"] in custom_screens.OPERATORS
        assert screen["education"].strip()


def test_screen_endpoints(client, monkeypatch):
    quotes = [_quote("GOOD", 100.0, roe=20.0, byselScore=75)]
    _patch_snapshot(monkeypatch, quotes)
    resp = client.post(
        "/market/screens/run",
        json={"filters": [{"field": "roe", "op": "gte", "value": 15}], "limit": 10},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["matched"] >= 1
    assert body["rows"][0]["symbol"] == "GOOD"
    assert body["notes"], "honesty notes always present"

    bad = client.post("/market/screens/run", json={"filters": [{"field": "nope", "op": "gt", "value": 1}]})
    assert bad.status_code == 400

    meta = client.get("/market/screens/meta")
    assert meta.status_code == 200
    meta_body = meta.json()
    assert "pe" in meta_body["fields"] and len(meta_body["starters"]) >= 10
    assert all(s["education"] for s in meta_body["starters"])