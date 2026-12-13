"""Custom market screens — the user's own ScanX-style screener, saved and re-runnable.

A screen is a list of filters over the SAME enriched rows the BYSEL scanner
computes (one delayed-quote snapshot + quality overlay), so a screen result and
the scanner always agree on the numbers. Filters on a field the snapshot does
not carry are impossible to satisfy — the engine reports them as excluded-by-
missing-data rather than silently passing or failing rows.
"""
from __future__ import annotations

import json
import logging
import time
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Tuple

from sqlalchemy.orm import Session

logger = logging.getLogger(__name__)

SCREEN_CACHE_TTL_SECONDS = 180
_CACHE: Dict[str, Tuple[float, Dict[str, Any]]] = {}
_CACHE_LOCK = __import__("threading").Lock()

OPERATORS = ("gt", "lt", "gte", "lte", "eq", "between")

# Fields a filter may address: flat keys from the enriched scanner row.
_FILTERABLE_FIELDS: Dict[str, Dict[str, str]] = {
    "byselScore": {"label": "BYSEL Score", "hint": "0–100 weighted blend"},
    "pctChange": {"label": "Today's change %", "hint": "vs previous close"},
    "volumeRatio": {"label": "Volume × average", "hint": "session volume ÷ 3-month average"},
    "pe": {"label": "P/E", "hint": "trailing"},
    "peg": {"label": "PEG", "hint": "PE ÷ growth"},
    "roe": {"label": "ROE %", "hint": "return on equity"},
    "roce": {"label": "ROCE %", "hint": "return on capital"},
    "debtToEquity": {"label": "D/E", "hint": "debt to equity"},
    "dividendYield": {"label": "Dividend yield %", "hint": "trailing"},
    "marketCap": {"label": "Market cap ₹", "hint": "in crores when large"},
    "priceToSales": {"label": "P/S", "hint": "price to sales"},
    "evEbitda": {"label": "EV/EBITDA", "hint": ""},
    "revenueGrowth": {"label": "Revenue growth %", "hint": "year over year"},
    "earningsGrowth": {"label": "Earnings growth %", "hint": "year over year"},
    "marginPct": {"label": "Operating margin %", "hint": ""},
    "pledge": {"label": "Promoter pledge %", "hint": "lower is cleaner"},
    "rsi": {"label": "RSI", "hint": "Wilder 14"},
    "last": {"label": "Price ₹", "hint": "last traded"},
}

# Built-in starter screens — curated, one-line teaching intent each.
STARTER_SCREENS: List[Dict[str, Any]] = [
    {
        "name": "Quality at a fair price",
        "definition": {
            "filters": [
                {"field": "roe", "op": "gte", "value": 15},
                {"field": "pe", "op": "gt", "value": 0},
                {"field": "pe", "op": "lt", "value": 25},
            ],
            "sortField": "byselScore", "sortDir": "desc",
        },
        "education": "ROE above 15% with a P/E under 25 — compounding businesses the market has not fully priced.",
    },
    {
        "name": "Deep value",
        "definition": {
            "filters": [
                {"field": "pe", "op": "gt", "value": 0},
                {"field": "pe", "op": "lt", "value": 15},
                {"field": "debtToEquity", "op": "lt", "value": 1.0},
            ],
            "sortField": "pe", "sortDir": "asc",
        },
        "education": "Cheap on earnings and not drowning in debt. Value traps exist — demand a reason for the discount.",
    },
    {
        "name": "Debt-free compounders",
        "definition": {
            "filters": [
                {"field": "debtToEquity", "op": "lt", "value": 0.3},
                {"field": "roce", "op": "gte", "value": 15},
            ],
            "sortField": "roce", "sortDir": "desc",
        },
        "education": "High ROCE with almost no debt — businesses that compound without leaning on lenders.",
    },
    {
        "name": "Dividend payers",
        "definition": {
            "filters": [
                {"field": "dividendYield", "op": "gte", "value": 2.0},
                {"field": "pe", "op": "gt", "value": 0},
                {"field": "pe", "op": "lt", "value": 30},
            ],
            "sortField": "dividendYield", "sortDir": "desc",
        },
        "education": "Yield above 2% with sane valuation. Check the payout history — one special dividend is not an income stream.",
    },
    {
        "name": "Momentum with volume",
        "definition": {
            "filters": [
                {"field": "pctChange", "op": "gte", "value": 2},
                {"field": "volumeRatio", "op": "gte", "value": 1.5},
            ],
            "sortField": "pctChange", "sortDir": "desc",
        },
        "education": "Up 2%+ on 1.5× normal volume — a move people actually traded. Volume-less moves fade.",
    },
    {
        "name": "Unusual volume today",
        "definition": {"filters": [{"field": "volumeRatio", "op": "gte", "value": 2.0}], "sortField": "volumeRatio", "sortDir": "desc"},
        "education": "Twice the usual churn. Institutions leave footprints in volume; find out which footprint before acting.",
    },
    {
        "name": "Oversold quality",
        "definition": {
            "filters": [
                {"field": "rsi", "op": "lt", "value": 40},
                {"field": "roe", "op": "gte", "value": 12},
            ],
            "sortField": "rsi", "sortDir": "asc",
        },
        "education": "Washed-out RSI on fundamentally sound names — the 'good company having a bad month' bucket.",
    },
    {
        "name": "Clean governance",
        "definition": {
            "filters": [
                {"field": "pledge", "op": "lte", "value": 5},
                {"field": "roe", "op": "gte", "value": 12},
            ],
            "sortField": "byselScore", "sortDir": "desc",
        },
        "education": "Minimal promoter pledge — promoters whose skin is in the game, not in the pawn shop.",
    },
    {
        "name": "Growth at work",
        "definition": {
            "filters": [
                {"field": "revenueGrowth", "op": "gte", "value": 10},
                {"field": "earningsGrowth", "op": "gte", "value": 10},
            ],
            "sortField": "earningsGrowth", "sortDir": "desc",
        },
        "education": "Double-digit top and bottom-line growth. Revenue without profit growth is just expensive churn.",
    },
    {
        "name": "High scores only",
        "definition": {"filters": [{"field": "byselScore", "op": "gte", "value": 70}], "sortField": "byselScore", "sortDir": "desc"},
        "education": "The BYSEL Score blends quality, valuation, trend and momentum. 70+ is the strong end of the scale.",
    },
]

_MISSING_FIELD_NOTE = (
    "A filter on data the snapshot does not carry cannot be satisfied — rows missing "
    "that field are listed as excluded rather than silently dropped."
)


def _row_field(row: Dict[str, Any], field: str) -> Optional[Any]:
    if field in row:
        return row.get(field)
    metrics = row.get("metrics")
    if isinstance(metrics, dict) and field in metrics:
        return metrics.get(field)
    return None


def _passes(value: Any, op: str, threshold: Any, threshold2: Any) -> Optional[bool]:
    """True/False when decidable; None when the row lacks the field."""
    if value is None or not isinstance(value, (int, float)):
        return None
    try:
        v = float(value)
        t = float(threshold)
    except (TypeError, ValueError):
        return None
    if op == "gt":
        return v > t
    if op == "gte":
        return v >= t
    if op == "lt":
        return v < t
    if op == "lte":
        return v <= t
    if op == "eq":
        return abs(v - t) < 1e-9
    if op == "between":
        try:
            t2 = float(threshold2)
        except (TypeError, ValueError):
            return None
        return min(t, t2) <= v <= max(t, t2)
    return None


def _clean_filters(raw: Any) -> List[Dict[str, Any]]:
    out: List[Dict[str, Any]] = []
    for f in raw or []:
        if not isinstance(f, dict):
            continue
        field = str(f.get("field") or "").strip()
        op = str(f.get("op") or "").strip()
        if field not in _FILTERABLE_FIELDS or op not in OPERATORS:
            raise ValueError(f"Unknown filter field '{field}' or operator '{op}'")
        value = f.get("value")
        if value is None:
            raise ValueError(f"Filter '{field}' needs a value")
        out.append(
            {
                "field": field,
                "op": op,
                "value": value,
                "value2": f.get("value2"),
            }
        )
    return out


def run_custom_screen(
    filters: List[Dict[str, Any]],
    sort_field: str = "byselScore",
    sort_dir: str = "desc",
    limit: int = 20,
    force_refresh: bool = False,
) -> Dict[str, Any]:
    """Run a screen over the shared scanner snapshot. Pure function of inputs."""
    filters = _clean_filters(filters)
    limit = min(max(int(limit or 20), 5), 50)
    sort_field = sort_field if sort_field in _FILTERABLE_FIELDS else "byselScore"
    sort_dir = "asc" if str(sort_dir).lower() == "asc" else "desc"

    cache_key = "run:" + json.dumps(
        {"f": filters, "s": sort_field, "d": sort_dir, "l": limit}, sort_keys=True, default=str
    )
    if not force_refresh:
        with _CACHE_LOCK:
            item = _CACHE.get(cache_key)
            if item and (time.time() - item[0]) < SCREEN_CACHE_TTL_SECONDS:
                payload = dict(item[1])
                payload["cached"] = True
                return payload

    from .live_scans import _quote_rows
    from .market_scanner import build_scanner_payload

    quotes, universe = _quote_rows()
    payload = build_scanner_payload(quotes, mode="long_term", limit=100)
    rows = payload.get("rows") or []

    matched: List[Dict[str, Any]] = []
    excluded_missing = 0
    for row in rows:
        verdicts = [_passes(_row_field(row, f["field"]), f["op"], f["value"], f.get("value2")) for f in filters]
        if any(v is None for v in verdicts):
            excluded_missing += 1
            continue
        if all(verdicts):
            matched.append(row)

    def sort_value(row: Dict[str, Any]) -> float:
        v = _row_field(row, sort_field)
        return float(v) if isinstance(v, (int, float)) else float("-inf")

    matched.sort(key=sort_value, reverse=(sort_dir == "desc"))
    used_fields = sorted({f["field"] for f in filters})
    payload_out = {
        "generatedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "rows": matched[:limit],
        "matched": len(matched),
        "scanned": len(rows),
        "excludedMissingData": excluded_missing,
        "universeSize": universe,
        "sortField": sort_field,
        "sortDir": sort_dir,
        "cached": False,
        "notes": [
            "Rows come from the same delayed snapshot as the scanner — numbers always agree.",
            "Educational screen, not a buy list. Verify on your broker terminal.",
            *( [_MISSING_FIELD_NOTE] if excluded_missing else [] ),
        ],
        "education": [
            _FILTERABLE_FIELDS[f]["label"] + (f" — {_FILTERABLE_FIELDS[f]['hint']}" if _FILTERABLE_FIELDS[f]["hint"] else "")
            for f in used_fields
        ],
    }
    with _CACHE_LOCK:
        if len(_CACHE) > 60:
            _CACHE.clear()
        _CACHE[cache_key] = (time.time(), payload_out)
    return payload_out


# --------------------------- persistence ---------------------------

def list_user_screens(db: Session, user_id: int) -> List[Dict[str, Any]]:
    from .database.db import UserScreenModel

    rows = (
        db.query(UserScreenModel)
        .filter(UserScreenModel.user_id == user_id)
        .order_by(UserScreenModel.updated_at.desc())
        .all()
    )
    out = []
    for r in rows:
        try:
            definition = json.loads(r.definition_json or "{}")
        except ValueError:
            definition = {}
        out.append({"id": r.id, "name": r.name, "definition": definition})
    return out


def create_user_screen(db: Session, user_id: int, name: str, definition: Dict[str, Any]) -> Dict[str, Any]:
    from .database.db import UserScreenModel

    cleaned = _clean_filters(definition.get("filters"))
    payload = {
        "filters": cleaned,
        "sortField": definition.get("sortField") or "byselScore",
        "sortDir": definition.get("sortDir") or "desc",
    }
    row = UserScreenModel(
        user_id=user_id,
        name=(name or "My screen").strip()[:80],
        definition_json=json.dumps(payload),
    )
    db.add(row)
    db.commit()
    db.refresh(row)
    return {"id": row.id, "name": row.name, "definition": payload}


def delete_user_screen(db: Session, user_id: int, screen_id: int) -> bool:
    from .database.db import UserScreenModel

    row = (
        db.query(UserScreenModel)
        .filter(UserScreenModel.id == screen_id, UserScreenModel.user_id == user_id)
        .first()
    )
    if not row:
        return False
    db.delete(row)
    db.commit()
    return True