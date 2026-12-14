"""Institutional flows and market valuation — FII/DII activity, bulk/block
deals, and index PE/PB/dividend-yield bands.

Data comes from NSE's public endpoints when the exchange answers. NSE blocks
datacenter IPs often, so every function returns an explicit honest empty state
(``source: "missing"``) instead of filling in numbers. Index valuation also
persists a daily snapshot locally, which is what makes "expensive vs its own
history" bands possible without any invented history.

Educational framing throughout: flows describe what big money DID, not what it
will do next.
"""
from __future__ import annotations

import logging
import os
import threading
import time
from datetime import date, datetime, timedelta, timezone
from typing import Any, Dict, List, Optional

logger = logging.getLogger(__name__)

FLOWS_CACHE_TTL_SECONDS = int(os.getenv("MARKET_FLOWS_CACHE_TTL_SECONDS", "900"))
_CACHE: Dict[str, tuple[float, Dict[str, Any]]] = {}
_CACHE_LOCK = threading.Lock()

_VALUATION_HISTORY_PATH = os.getenv(
    "INDEX_VALUATION_HISTORY_PATH",
    os.path.join(os.path.dirname(__file__), "llm_data", "index_valuation_history.jsonl"),
)
_VALUATION_BAND_DAYS = 180

_FII_DII_URL = "https://www.nseindia.com/api/fiidiiTradeReact"
_BULK_DEALS_URL = "https://www.nseindia.com/api/bulk-deals?index=equities"
_BLOCK_DEALS_URL = "https://www.nseindia.com/api/block-deals"
_INDEX_PE_URL = "https://www.nseindia.com/api/NextApi/apiClient/marketStatus"

_FLOWS_EDUCATION = [
    "FII = Foreign Institutional Investor, DII = Domestic Institutional Investor. Their net buy/sell figures (in ₹ crore) show whether big money added or pulled back.",
    "Institutional flows are a crowd-positioning read, not a prediction. FIIs buying after a long selling streak matters more than one good day.",
    "A bulk deal is one party trading ≥0.5% of a company's shares in a session; a block deal is a negotiated ₹5 crore+ trade through a special window. Both can move prices — check who bought/sold.",
]


def _now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _cache_get(key: str) -> Optional[Dict[str, Any]]:
    with _CACHE_LOCK:
        item = _CACHE.get(key)
        if item and (time.time() - item[0]) < FLOWS_CACHE_TTL_SECONDS:
            payload = dict(item[1])
            payload["cached"] = True
            return payload
    return None


def _cache_put(key: str, payload: Dict[str, Any]) -> Dict[str, Any]:
    with _CACHE_LOCK:
        if len(_CACHE) > 40:
            _CACHE.clear()
        _CACHE[key] = (time.time(), dict(payload))
    return dict(payload)


def _nse_json(url: str, timeout: int = 12) -> Optional[Any]:
    try:
        from .derivatives_data import _nse_session

        session = _nse_session()
        resp = session.get(url, timeout=timeout)
        if resp.status_code != 200:
            logger.debug("flows fetch HTTP %s for %s", resp.status_code, url)
            return None
        return resp.json()
    except Exception as exc:
        logger.debug("flows fetch failed for %s: %s", url, exc)
        return None


# ------------------------------- FII / DII -------------------------------

def _fii_dii_rows() -> List[Dict[str, Any]]:
    raw = _nse_json(_FII_DII_URL)
    if not isinstance(raw, list) or not raw:
        return []
    rows: List[Dict[str, Any]] = []
    for item in raw:
        if not isinstance(item, dict):
            continue
        category = str(item.get("category") or "").strip()
        date_text = str(item.get("date") or "").strip()
        if not category:
            continue

        def _num(key: str) -> Optional[float]:
            v = str(item.get(key) or "").replace(",", "").strip()
            if not v:
                return None
            try:
                return round(float(v), 2)
            except ValueError:
                return None

        rows.append(
            {
                "category": category,
                "date": date_text,
                "buyCr": _num("buyValue"),
                "sellCr": _num("sellValue"),
                "netCr": _num("netValue"),
            }
        )
    # Institutional rows (FII/DII) first — the learner reads those first.
    rows.sort(key=lambda r: (0 if ("fii" in r["category"].lower() or "fpi" in r["category"].lower()) else 1, r["category"]))
    return rows


def get_fii_dii(force_refresh: bool = False) -> Dict[str, Any]:
    key = "fii_dii"
    if not force_refresh:
        cached = _cache_get(key)
        if cached:
            return cached
    rows = _fii_dii_rows()
    institutional = [r for r in rows if "fii" in r["category"].lower() or "fpi" in r["category"].lower()]
    latest = institutional[0] if institutional else None
    payload = {
        "generatedAt": _now_iso(),
        "rows": rows,
        "latestEquity": latest,
        "source": "nse" if rows else "missing",
        "cached": False,
        "notes": [
            "Live NSE FII/DII activity snapshot (best effort)."
        ] if rows else [
            "The NSE FII/DII feed did not load (the exchange blocks datacenter IPs often). "
            "Nothing is filled in — check nseindia.com directly for today's figures.",
        ],
        "education": _FLOWS_EDUCATION[:2],
    }
    return _cache_put(key, payload)


# --------------------------- bulk / block deals ---------------------------

def _deal_rows(url: str) -> List[Dict[str, Any]]:
    raw = _nse_json(url)
    if not isinstance(raw, list):
        return []
    out: List[Dict[str, Any]] = []
    for item in raw[:40]:
        if not isinstance(item, dict):
            continue
        date_text = str(item.get("date") or "").strip()
        symbol = str(item.get("symbol") or item.get("companyName") or "").strip().upper()
        if not symbol:
            continue
        client = str(item.get("clientName") or "").strip()
        row = {
            "date": date_text,
            "symbol": symbol,
            "client": client,
            "buyQty": _int_or_none(item.get("buyQty")),
            "sellQty": _int_or_none(item.get("sellQty")),
            "buyPrice": _float_or_none(item.get("buyPrice")),
            "sellPrice": _float_or_none(item.get("sellPrice")),
        }
        if row["buyQty"] or row["sellQty"]:
            out.append(row)
    return out


def _int_or_none(v: Any) -> Optional[int]:
    try:
        s = str(v).replace(",", "").strip()
        return int(float(s)) if s else None
    except (TypeError, ValueError):
        return None


def _float_or_none(v: Any) -> Optional[float]:
    try:
        s = str(v).replace(",", "").strip()
        return round(float(s), 2) if s else None
    except (TypeError, ValueError):
        return None


def get_bulk_block_deals(force_refresh: bool = False) -> Dict[str, Any]:
    key = "deals"
    if not force_refresh:
        cached = _cache_get(key)
        if cached:
            return cached
    bulk = _deal_rows(_BULK_DEALS_URL)
    block = _deal_rows(_BLOCK_DEALS_URL)
    payload = {
        "generatedAt": _now_iso(),
        "bulk": bulk,
        "block": block,
        "source": "nse" if (bulk or block) else "missing",
        "cached": False,
        "notes": [
            "Latest NSE bulk and block deals (best effort)."
        ] if (bulk or block) else [
            "The NSE deals feed did not load (the exchange blocks datacenter IPs often). "
            "Nothing is filled in — check nseindia.com directly for today's deals.",
        ],
        "education": [_FLOWS_EDUCATION[2]],
    }
    return _cache_put(key, payload)


# --------------------------- deliverable % ---------------------------

# NSE publishes end-of-day deliverable data per symbol. It is yesterday's
# picture, and that is exactly its value: unhurried, post-close truth about
# who took delivery versus who flipped intraday.
_DELIV_URL_TEMPLATE = (
    "https://nsearchives.nseindia.com/products/content/sec_bhavdata_full_{dmy}.csv"
)
_DELIV_CACHE_TTL_SECONDS = int(os.getenv("DELIVERY_CACHE_TTL_SECONDS", "1800"))


def _last_trading_days(count: int = 7) -> List[str]:
    out: List[str] = []
    day = date.today()
    while len(out) < count:
        day = day - timedelta(days=1)
        if day.weekday() < 5:  # Mon–Fri; holidays just 404 and we walk further back
            out.append(day.strftime("%d%m%Y"))
    return out


def _fetch_deliverable_rows() -> List[Dict[str, Any]]:
    import csv
    import io

    try:
        import requests

        session = requests.Session()
    except Exception as exc:
        logger.debug("delivery session failed: %s", exc)
        return []
    try:
        session.headers.update({"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64)", "Accept": "text/csv,*/*"})
    except Exception as exc:
        logger.debug("delivery headers failed: %s", exc)

    for dmy in _last_trading_days(7):
        try:
            resp = session.get(_DELIV_URL_TEMPLATE.format(dmy=dmy), timeout=15)
            if resp.status_code != 200 or not resp.text or "SYMBOL" not in resp.text[:2000]:
                continue
            reader = csv.DictReader(io.StringIO(resp.text))
            rows: List[Dict[str, Any]] = []
            for row in reader:
                clean = {(k or "").strip(): (v or "").strip() for k, v in row.items()}
                symbol = clean.get("SYMBOL", "").upper()
                if not symbol:
                    continue
                try:
                    deliv_pct = float(clean.get("DELIV_PER") or 0.0)
                    close = float(clean.get("CLOSE_PRICE") or 0.0)
                    pct = float(clean.get("CHANGE") or 0.0)  # CHANGE is in ₹? NSE bhav gives CHANGE in %? keep raw
                except ValueError:
                    continue
                rows.append(
                    {
                        "symbol": symbol,
                        "close": round(close, 2),
                        "deliveryPct": round(deliv_pct, 1),
                        "series": clean.get("SERIES", ""),
                    }
                )
            if rows:
                rows.sort(key=lambda r: -r["deliveryPct"])
                return rows
        except Exception as exc:
            logger.debug("deliverable fetch failed for %s: %s", dmy, exc)
            continue
    return []


def _delivery_scan_rows(min_pct: float, max_pct: Optional[float], limit: int) -> Tuple[List[Dict[str, Any]], int]:
    all_rows = _fetch_deliverable_rows()
    if not all_rows:
        return [], 0
    from .market_scanner import NIFTY50_UNIVERSE

    universe = set(NIFTY50_UNIVERSE)
    filtered = [
        r for r in all_rows
        if r["symbol"] in universe
        and r["deliveryPct"] >= min_pct
        and (max_pct is None or r["deliveryPct"] <= max_pct)
    ]
    return filtered[:limit], len(universe)


_DELIVERY_EDUCATION = [
    "Deliverable % is the share of traded quantity that investors kept (demat delivery) rather than traded back intraday. High delivery on an up-day is accumulation; low delivery on a spike is mostly intraday flipping.",
    "This is end-of-day data — yesterday's session. It moves slower than live scans and that is the point: it is harder to fake than a price spike.",
    "Delivery data on its own is context, not a signal. Combine with the trend and with why the volume appeared (results, news, block deals).",
]


def get_delivery_scans(force_refresh: bool = False) -> Dict[str, Any]:
    """High/low deliverable-% boards over the NIFTY-50 universe (EOD data)."""
    key = "delivery"
    if not force_refresh:
        cached = _cache_get(key)
        if cached:
            return cached
    high_rows, universe = _delivery_scan_rows(min_pct=60.0, max_pct=None, limit=15)
    low_rows, _ = _delivery_scan_rows(min_pct=0.0, max_pct=20.0, limit=15)
    have = bool(high_rows or low_rows)
    payload = {
        "generatedAt": _now_iso(),
        "dataDate": "previous trading day",
        "highDelivery": high_rows,
        "lowDelivery": low_rows,
        "source": "nse" if have else "missing",
        "cached": False,
        "notes": [
            "End-of-day deliverable data from NSE — the previous trading session."
        ] if have else [
            "The NSE deliverable report did not load (archives block datacenter IPs sometimes). "
            "Nothing is filled in — check nseindia.com → products → securities deliverable data.",
        ],
        "education": _DELIVERY_EDUCATION,
    }
    return _cache_put(key, payload)


# --------------------------- index valuation ---------------------------

_INDEXES = ("NIFTY 50", "NIFTY MIDCAP 100", "NIFTY BANK")

_INDEXES = ("NIFTY 50", "NIFTY MIDCAP 100", "NIFTY BANK")


def _valuation_rows(raw: Any) -> List[Dict[str, Any]]:
    """Parse PE/PB/DivYield per index from the NSE response shape."""
    if not isinstance(raw, dict):
        return []
    data = raw.get("data")
    if not isinstance(data, list):
        return []
    out: List[Dict[str, Any]] = []
    for item in data:
        if not isinstance(item, dict):
            continue
        index = str(item.get("index") or item.get("name") or "").strip().upper()
        if not index:
            continue
        pe = _float_or_none(item.get("pe"))
        pb = _float_or_none(item.get("pb"))
        div_yield = _float_or_none(item.get("divYield") or item.get("dividendYield"))
        if pe is None and pb is None:
            continue
        out.append({"index": index, "pe": pe, "pb": pb, "divYield": div_yield})
    return out


def _load_history() -> List[Dict[str, Any]]:
    try:
        with open(_VALUATION_HISTORY_PATH, "r", encoding="utf-8") as fh:
            lines = [line for line in fh.read().splitlines() if line.strip()]
        import json

        return [json.loads(line) for line in lines[-_VALUATION_BAND_DAYS * len(_INDEXES):]]
    except Exception:
        return []


def _append_history(rows: List[Dict[str, Any]]) -> None:
    try:
        os.makedirs(os.path.dirname(_VALUATION_HISTORY_PATH), exist_ok=True)
        import json

        with open(_VALUATION_HISTORY_PATH, "a", encoding="utf-8") as fh:
            for row in rows:
                fh.write(json.dumps(row, separators=(",", ":")) + "\n")
    except Exception as exc:
        logger.debug("valuation history append failed: %s", exc)


def _band(today: Optional[float], history: List[float]) -> Dict[str, Any]:
    if today is None:
        return {"min": None, "max": None, "percentile": None}
    window = [h for h in history if h is not None][-_VALUATION_BAND_DAYS:]
    if len(window) < 20:
        # Not enough own history yet — the honest state is "building".
        return {"min": min(window) if window else None, "max": max(window) if window else None, "percentile": None}
    below = sum(1 for h in window if h < today)
    return {
        "min": round(min(window), 2),
        "max": round(max(window), 2),
        "percentile": round(100.0 * below / len(window), 1),
    }


def get_market_valuation(force_refresh: bool = False) -> Dict[str, Any]:
    key = "valuation"
    if not force_refresh:
        cached = _cache_get(key)
        if cached:
            return cached
    raw = _nse_json(_INDEX_PE_URL)
    rows = _valuation_rows(raw)
    rows = [r for r in rows if r["index"] in _INDEXES or "NIFTY" in r["index"]]
    today_iso = date.today().isoformat()
    if rows:
        history = _load_history()
        if not any(row.get("date") == today_iso for row in history):
            _append_history([{**r, "date": today_iso} for r in rows])
            history = _load_history()
        enriched: List[Dict[str, Any]] = []
        for r in rows:
            pe_history = [h.get("pe") for h in history if h.get("index") == r["index"]]
            pb_history = [h.get("pb") for h in history if h.get("index") == r["index"]]
            enriched.append(
                {
                    **r,
                    "peBand": _band(r.get("pe"), pe_history),
                    "pbBand": _band(r.get("pb"), pb_history),
                }
            )
        rows = enriched
    payload = {
        "generatedAt": _now_iso(),
        "indexes": rows,
        "source": "nse" if rows else "missing",
        "cached": False,
        "notes": [
            "PE/PB/dividend yield from NSE; bands come from BYSEL's own stored daily history."
        ] if rows else [
            "The index valuation feed did not load (the exchange blocks datacenter IPs often). "
            "Nothing is filled in — check nseindia.com directly.",
        ],
        "education": [
            "Valuation is what you pay; quality is what you get. An index PE in its top band means you are paying historically rich prices — not that a fall is due.",
            "Percentiles need history: BYSEL builds its own bands from daily snapshots, so bands firm up as the app collects days.",
            "Dividend yield moving up with a flat index often means payouts rose — or prices fell. Check which.",
        ],
    }
    return _cache_put(key, payload)