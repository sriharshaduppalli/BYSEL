"""Live market scans — the ScanX-style real-time board, computed honestly.

Two families:
- Quote scans (52-week extremes, day extremes, unusual volume, big movers)
  run off the same delayed Yahoo print the scanner uses. No invented data.
- Pivot scans (R1 breakout / S1 breakdown) need the previous session's OHLC,
  so they fetch 5-day history per symbol over a bounded universe with a
  thread pool and their own cache.
- F&O scans read OI/basis off the NSE futures rows only when the exchange
  answers. On datacenter IPs NSE often blocks; those scans then return an
  explicit empty state, never synthetic OI.

Everything here is educational. Rows carry the numbers a learner checks
against the broker screen before acting.
"""
from __future__ import annotations

import logging
import os
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Tuple

logger = logging.getLogger(__name__)

SCAN_CACHE_TTL_SECONDS = int(os.getenv("LIVE_SCAN_CACHE_TTL_SECONDS", "300"))
_PIVOT_CACHE_TTL_SECONDS = int(os.getenv("LIVE_SCAN_PIVOT_TTL_SECONDS", "900"))
_FO_CACHE_TTL_SECONDS = int(os.getenv("LIVE_SCAN_FNO_TTL_SECONDS", "600"))
_CACHE_LOCK = threading.Lock()
_SCAN_CACHE: Dict[str, Tuple[float, Dict[str, Any]]] = {}
_MAX_CACHE_ITEMS = 24

# Liquid stock F&O names we will touch for OI scans — bounded on purpose so a
# scan never opens 200 exchange connections.
_FO_STOCK_UNIVERSE: Tuple[str, ...] = (
    "RELIANCE", "HDFCBANK", "ICICIBANK", "SBIN", "INFY", "TCS",
    "AXISBANK", "KOTAKBANK", "LT", "ITC", "BHARTIARTL", "BAJFINANCE",
    "MARUTI", "TITAN", "SUNPHARMA", "M&M", "TATASTEEL", "JSWSTEEL",
    "ADANIENT", "HINDALCO", "TATAPOWER", "DLF", "BPCL", "CIPLA",
)
_FO_INDEX_UNIVERSE: Tuple[str, ...] = ("NIFTY", "BANKNIFTY", "FINNIFTY")

QUOTE_SCAN_MODES: Tuple[str, ...] = (
    "day_high",
    "day_low",
    "at_52w_high",
    "at_52w_low",
    "near_52w_high",
    "near_52w_low",
    "fall_from_52w_high",
    "rise_from_52w_low",
    "unusual_volume",
    "big_mover_up",
    "big_mover_down",
)
HISTORY_SCAN_MODES: Tuple[str, ...] = (
    "pivot_breakout",
    "pivot_breakdown",
)
LIVE_SCAN_MODES: Tuple[str, ...] = QUOTE_SCAN_MODES + HISTORY_SCAN_MODES

_SCAN_LABELS: Dict[str, str] = {
    "day_high": "At day high",
    "day_low": "At day low",
    "at_52w_high": "At 52-week high",
    "at_52w_low": "At 52-week low",
    "near_52w_high": "Nearing 52-week high (within 2.5%)",
    "near_52w_low": "Nearing 52-week low (within 2.5%)",
    "fall_from_52w_high": "Fallen 5%+ from 52-week high",
    "rise_from_52w_low": "Risen 5%+ from 52-week low",
    "unusual_volume": "Unusual volume (2× average)",
    "big_mover_up": "Big movers up (5%+)",
    "big_mover_down": "Big movers down (5%+)",
    "pivot_breakout": "Pivot R1 breakout",
    "pivot_breakdown": "Pivot S1 breakdown",
}

_SCAN_EDUCATION: Dict[str, List[str]] = {
    "day_high": [
        "Day high is today's highest traded price. Closing at it often means buyers stayed in control all session.",
        "One print is not a trend — check whether volume backed the move.",
    ],
    "at_52w_high": [
        "A 52-week high means nobody who bought this year is underwater. Momentum funds often buy here — but chases can hurt.",
        "Strong stocks tend to keep making highs; weak breakouts fail within days. Watch follow-through volume.",
    ],
    "near_52w_high": [
        "Within 2.5% of the 52-week high — the breakout zone. A close above the old high on high volume is the classic entry textbook traders wait for.",
    ],
    "at_52w_low": [
        "A 52-week low means everyone who bought this year is losing. 'Cheap' can get much cheaper — falling knives need a reversal signal first.",
    ],
    "fall_from_52w_high": [
        "Down 5%+ from the yearly high. Could be a healthy pullback in an uptrend or the start of a breakdown — the 50-day average helps you tell them apart.",
    ],
    "rise_from_52w_low": [
        "Up 5%+ from the yearly low. Early recovery candidates — but lows exist because something broke. Demand evidence the business is repairing.",
    ],
    "unusual_volume": [
        "Volume at least twice the 3-month average. Institutions leave footprints in volume — a price move nobody traded is noise.",
        "Unusual volume WITH a price direction matters; unusual volume on a flat price is accumulation or distribution — check the close vs the open.",
    ],
    "big_mover_up": [
        "Up 5%+ today — results, news, or block deals. India also has circuit bands that cap daily moves; a stock pinned near +10% or +20% cannot be bought above the band.",
    ],
    "big_mover_down": [
        "Down 5%+ today. Check whether the whole sector moved (macro) or just this name (idiosyncratic) before reacting.",
    ],
    "pivot_breakout": [
        "Classic floor pivots from yesterday's range: R1 = 2P − L where P = (H+L+C)/3. Breaking R1 with volume is an intraday bullish continuation cue.",
        "Pivots are self-fulfilling only while enough traders watch them — they work best on liquid NIFTY-50 names.",
    ],
    "pivot_breakdown": [
        "S1 = 2P − H from yesterday's range. Breaking S1 with volume is an intraday bearish continuation cue.",
    ],
}


def _now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _cached(key: str, ttl: float) -> Optional[Dict[str, Any]]:
    with _CACHE_LOCK:
        item = _SCAN_CACHE.get(key)
        if item and (time.time() - item[0]) < ttl:
            payload = dict(item[1])
            payload["cached"] = True
            return payload
        if item is None and len(_SCAN_CACHE) >= _MAX_CACHE_ITEMS:
            for stale in sorted(_SCAN_CACHE, key=lambda k: _SCAN_CACHE[k][0])[:-8]:
                _SCAN_CACHE.pop(stale, None)
    return None


def _store(key: str, payload: Dict[str, Any]) -> Dict[str, Any]:
    with _CACHE_LOCK:
        _SCAN_CACHE[key] = (time.time(), dict(payload))
    return dict(payload)


def _quote_rows() -> Tuple[List[Dict[str, Any]], int]:
    """One shared delayed-quote snapshot for all quote scans."""
    from .market_scanner import scanner_universe

    symbols = scanner_universe()
    try:
        from .market_data import fetch_quotes

        quotes = fetch_quotes(
            symbols,
            max_age_seconds=180,
            batch_size=max(50, len(symbols)),
            yf_threads=True,
            individual_fallback=False,
        ) or []
    except TypeError:
        try:
            from .market_data import fetch_quotes

            quotes = fetch_quotes(symbols) or []
        except Exception as exc:
            logger.warning("live_scans.quotes_failed reason=%s", exc)
            quotes = []
    except Exception as exc:
        logger.warning("live_scans.quotes_failed reason=%s", exc)
        quotes = []
    rows = [q for q in quotes if isinstance(q, dict) and (q.get("last") or 0) > 0]
    return rows, len(symbols)


def _name_for(symbol: str) -> str:
    try:
        from .market_data import get_stock_name

        return str(get_stock_name(symbol) or "")
    except Exception:
        return ""


def _pct_from(last: float, ref: Optional[float]) -> Optional[float]:
    if not ref or ref <= 0 or last <= 0:
        return None
    return round(((last - ref) / ref) * 100.0, 2)


def _scan_from_quote(q: Dict[str, Any], mode: str) -> Optional[Tuple[str, Optional[float]]]:
    """Return (detail, scanValue) when the quote matches the scan, else None."""
    last = float(q.get("last") or 0.0)
    if last <= 0:
        return None
    day_high = q.get("high")
    day_low = q.get("low")
    w52h = q.get("fiftyTwoWeekHigh")
    w52l = q.get("fiftyTwoWeekLow")
    volume = int(q.get("volume") or 0)
    avg_volume = int(q.get("avgVolume") or 0)
    pct = float(q.get("pctChange") or 0.0)

    if mode == "day_high":
        ref = float(day_high or 0.0)
        if ref > 0 and last >= ref * 0.998:
            return ("At the day's high — buyers in control into the print", 0.0)
    elif mode == "day_low":
        ref = float(day_low or 0.0)
        if ref > 0 and last <= ref * 1.002:
            return ("At the day's low — sellers in control into the print", 0.0)
    elif mode == "at_52w_high":
        ref = float(w52h or 0.0)
        if ref > 0 and last >= ref * 0.998:
            return ("New 52-week high territory", 0.0)
    elif mode == "at_52w_low":
        ref = float(w52l or 0.0)
        if ref > 0 and last <= ref * 1.002:
            return ("At 52-week low territory", 0.0)
    elif mode == "near_52w_high":
        ref = float(w52h or 0.0)
        if ref > 0 and last < ref * 0.998 and last >= ref * 0.975:
            d = _pct_from(last, ref) or 0.0
            return (f"{abs(d):.1f}% below the 52-week high", d)
    elif mode == "near_52w_low":
        ref = float(w52l or 0.0)
        if ref > 0 and last > ref * 1.002 and last <= ref * 1.025:
            d = _pct_from(last, ref) or 0.0
            return (f"{d:.1f}% above the 52-week low", d)
    elif mode == "fall_from_52w_high":
        ref = float(w52h or 0.0)
        d = _pct_from(last, ref)
        if d is not None and d <= -5.0:
            return (f"Down {abs(d):.1f}% from the 52-week high", d)
    elif mode == "rise_from_52w_low":
        ref = float(w52l or 0.0)
        d = _pct_from(last, ref)
        if d is not None and d >= 5.0:
            return (f"Up {d:.1f}% from the 52-week low", d)
    elif mode == "unusual_volume":
        if volume > 0 and avg_volume > 0 and volume >= 2.0 * avg_volume:
            ratio = volume / avg_volume
            return (f"Volume {ratio:.1f}× the 3-month average", round(ratio, 2))
    elif mode == "big_mover_up":
        if pct >= 5.0:
            return (f"Up {pct:.1f}% today", pct)
    elif mode == "big_mover_down":
        if pct <= -5.0:
            return (f"Down {abs(pct):.1f}% today", pct)
    return None


def _build_quote_scan(mode: str, limit: int, force_refresh: bool) -> Dict[str, Any]:
    key = f"quote:{mode}:{limit}"
    if not force_refresh:
        cached = _cached(key, SCAN_CACHE_TTL_SECONDS)
        if cached:
            return cached
    quotes, universe = _quote_rows()
    rows: List[Dict[str, Any]] = []
    for q in quotes:
        hit = _scan_from_quote(q, mode)
        if not hit:
            continue
        detail, value = hit
        symbol = str(q.get("symbol") or "").strip().upper()
        rows.append(
            {
                "symbol": symbol,
                "name": _name_for(symbol),
                "last": round(float(q.get("last") or 0.0), 2),
                "pctChange": round(float(q.get("pctChange") or 0.0), 2),
                "detail": detail,
                "scanValue": value,
                "volume": int(q.get("volume") or 0) or None,
                "avgVolume": int(q.get("avgVolume") or 0) or None,
            }
        )
    rows.sort(key=lambda r: (abs(float(r.get("scanValue") or 0)), -r["pctChange"]), reverse=True)
    payload = {
        "mode": mode,
        "label": _SCAN_LABELS.get(mode, mode),
        "generatedAt": _now_iso(),
        "universeSize": universe,
        "quotedCount": len(quotes),
        "rows": rows[:limit],
        "cached": False,
        "notes": [
            "Delayed quotes (Yahoo), refreshed at most every 5 minutes while this scan stays open.",
            "Educational scan — verify on your broker screen before acting.",
        ],
        "education": _SCAN_EDUCATION.get(mode, []),
    }
    return _store(key, payload)


def _classic_pivots(prev_high: float, prev_low: float, prev_close: float) -> Optional[Dict[str, float]]:
    if prev_high <= 0 or prev_low <= 0 or prev_close <= 0:
        return None
    p = (prev_high + prev_low + prev_close) / 3.0
    return {
        "P": p,
        "R1": 2 * p - prev_low,
        "S1": 2 * p - prev_high,
        "R2": p + (prev_high - prev_low),
        "S2": p - (prev_high - prev_low),
        "R3": prev_high + 2 * (p - prev_low),
        "S3": prev_low - 2 * (prev_high - p),
    }


def _prev_day_ohlc(symbol: str) -> Optional[Tuple[float, float, float]]:
    """(high, low, close) of the last completed session."""
    try:
        from .market_data import fetch_quote_history

        candles = fetch_quote_history(symbol, period="5d", interval="1d")
        if not candles:
            return None
        last_bar = candles[-1]
        if len(candles) >= 2:
            try:
                ts = int(last_bar.get("timestamp") or 0)
                bar_day = datetime.fromtimestamp(ts / 1000, tz=timezone.utc).date() if ts else None
            except Exception:
                bar_day = None
            if bar_day == datetime.now(timezone.utc).date():
                last_bar = candles[-2]
        high = float(last_bar.get("high") or 0.0)
        low = float(last_bar.get("low") or 0.0)
        close = float(last_bar.get("close") or 0.0)
        if high <= 0 or low <= 0 or close <= 0:
            return None
        return high, low, close
    except Exception as exc:
        logger.debug("live_scans.history_failed symbol=%s reason=%s", symbol, exc)
        return None


def _pivot_row(symbol: str, q: Dict[str, Any], pivots: Dict[str, float], level: str, detail: str) -> Dict[str, Any]:
    return {
        "symbol": symbol,
        "name": _name_for(symbol),
        "last": round(float(q.get("last") or 0.0), 2),
        "pctChange": round(float(q.get("pctChange") or 0.0), 2),
        "detail": f"{detail} (P {pivots['P']:.0f}, {level} {pivots[level]:.0f})",
        "scanValue": round(pivots[level], 2),
        "volume": int(q.get("volume") or 0) or None,
        "avgVolume": int(q.get("avgVolume") or 0) or None,
    }


def _build_pivot_scan(mode: str, limit: int, force_refresh: bool) -> Dict[str, Any]:
    key = f"pivot:{mode}:{limit}"
    if not force_refresh:
        cached = _cached(key, _PIVOT_CACHE_TTL_SECONDS)
        if cached:
            return cached
    from .market_scanner import NIFTY50_UNIVERSE

    universe = [s for s in NIFTY50_UNIVERSE][:40]
    with ThreadPoolExecutor(max_workers=8) as pool:
        results = list(pool.map(_prev_day_ohlc, universe))
    pivots_by_symbol: Dict[str, Dict[str, float]] = {}
    fetched = 0
    for symbol, ohlc in zip(universe, results):
        if not ohlc:
            continue
        fetched += 1
        high, low, close = ohlc
        pivots = _classic_pivots(high, low, close)
        if pivots:
            pivots_by_symbol[symbol] = pivots
    quotes = _quote_rows()[0]
    rows: List[Dict[str, Any]] = []
    for q in quotes:
        symbol = str(q.get("symbol") or "").upper()
        pivots = pivots_by_symbol.get(symbol)
        if not pivots:
            continue
        last = float(q.get("last") or 0.0)
        if last <= 0:
            continue
        if mode == "pivot_breakout" and last > pivots["R1"]:
            rows.append(_pivot_row(symbol, q, pivots, "R1", "broke above yesterday's R1"))
        elif mode == "pivot_breakdown" and last < pivots["S1"]:
            rows.append(_pivot_row(symbol, q, pivots, "S1", "broke below yesterday's S1"))
    rows.sort(key=lambda r: -r["pctChange"])
    payload = {
        "mode": mode,
        "label": _SCAN_LABELS.get(mode, mode),
        "generatedAt": _now_iso(),
        "universeSize": len(universe),
        "quotedCount": fetched,
        "rows": rows[:limit],
        "cached": False,
        "notes": [
            "Pivots use the previous completed session's high/low/close; current price is the delayed print.",
            "A breakout cue without volume behind it fails often — always check the tape.",
        ],
        "education": _SCAN_EDUCATION.get(mode, []),
    }
    return _store(key, payload)


def get_live_scans(mode: str = "unusual_volume", limit: int = 20, force_refresh: bool = False) -> Dict[str, Any]:
    normalized = (mode or "").strip().lower()
    if normalized not in LIVE_SCAN_MODES:
        raise ValueError(f"mode must be one of {', '.join(LIVE_SCAN_MODES)}")
    limit = min(max(int(limit or 20), 5), 50)
    if normalized in HISTORY_SCAN_MODES:
        return _build_pivot_scan(normalized, limit, force_refresh)
    return _build_quote_scan(normalized, limit, force_refresh)


# ------------------------------- F&O scans -------------------------------

_BUILDUP_LABELS = {
    "long_buildup": "Long build-up (price up, OI up)",
    "short_buildup": "Short build-up (price down, OI up)",
    "short_covering": "Short covering (price up, OI down)",
    "long_unwinding": "Long unwinding (price down, OI down)",
}

_FO_EDUCATION = [
    "Open interest (OI) is the number of live futures contracts. Rising OI means new money entered; falling OI means positions closed.",
    "Price up + OI up = long build-up (bulls adding). Price down + OI up = short build-up (bears adding). Price up + OI down = short covering. Price down + OI down = long unwinding.",
    "Basis = futures − spot. A positive basis (contango) is normal; a NEGATIVE basis (backwardation) signals panic or heavy shorting.",
    "PCR above 1.2 means put writers dominate (often a bullish floor); below 0.8 call writers dominate. Extremes are contrarian cues, not entry signals.",
    "Educational read of exchange OI — verify on your broker terminal before acting.",
]


def _fo_rows() -> List[Dict[str, Any]]:
    from .derivatives_data import fetch_nse_futures_contracts

    symbols = [*_FO_INDEX_UNIVERSE, *_FO_STOCK_UNIVERSE]
    with ThreadPoolExecutor(max_workers=6) as pool:
        boards = list(pool.map(fetch_nse_futures_contracts, symbols))
    rows: List[Dict[str, Any]] = []
    for symbol, board in zip(symbols, boards):
        if not isinstance(board, dict):
            continue
        contracts = board.get("contracts") or []
        if not contracts:
            continue
        front = contracts[0]
        last = float(front.get("last") or 0.0)
        if last <= 0:
            continue
        pct = float(front.get("pctChange") or 0.0)
        oi = front.get("oi")
        oi_change = front.get("oiChange")
        build = ""
        if oi is not None and oi_change is not None:
            oi_up = float(oi_change) > 0
            if pct >= 0 and oi_up:
                build = "long_buildup"
            elif pct < 0 and oi_up:
                build = "short_buildup"
            elif pct >= 0:
                build = "short_covering"
            else:
                build = "long_unwinding"
        rows.append(
            {
                "symbol": symbol,
                "contractSymbol": str(front.get("contractSymbol") or ""),
                "expiry": str(front.get("expiry") or ""),
                "last": round(last, 2),
                "pctChange": round(pct, 2),
                "basis": front.get("basis"),
                "oi": oi,
                "oiChange": oi_change,
                "buildUp": build,
                "buildUpLabel": _BUILDUP_LABELS.get(build, ""),
                "source": str(board.get("source") or "nse"),
            }
        )
    return rows


def _pcr_rows() -> List[Dict[str, Any]]:
    from .derivatives_data import fetch_nse_option_chain

    out: List[Dict[str, Any]] = []
    for index in ("NIFTY", "BANKNIFTY"):
        try:
            chain = fetch_nse_option_chain(symbol=index, expiry="")
        except Exception as exc:
            logger.debug("live_scans.pcr_failed symbol=%s reason=%s", index, exc)
            chain = None
        contracts = (chain or {}).get("contracts") or []
        pcr = (chain or {}).get("pcr")
        if not contracts or not pcr:
            out.append({"symbol": index, "pcr": None, "label": "", "source": "missing"})
            continue
        pcr_f = float(pcr)
        if pcr_f > 1.2:
            label = "Put-heavy floor (PCR > 1.2) — contrarian bullish zone"
        elif pcr_f < 0.8:
            label = "Call-heavy ceiling (PCR < 0.8) — contrarian bearish zone"
        else:
            label = "Balanced positioning"
        out.append(
            {
                "symbol": index,
                "pcr": round(pcr_f, 2),
                "label": label,
                "source": str((chain or {}).get("source") or "nse"),
            }
        )
    return out


def get_fo_scan_pack(force_refresh: bool = False) -> Dict[str, Any]:
    key = "fo:pack"
    if not force_refresh:
        cached = _cached(key, _FO_CACHE_TTL_SECONDS)
        if cached:
            return cached
    rows = _fo_rows()
    indices = [r for r in rows if r["symbol"] in _FO_INDEX_UNIVERSE]
    stocks = [r for r in rows if r["symbol"] not in _FO_INDEX_UNIVERSE]
    stocks.sort(key=lambda r: -abs(float(r.get("oiChange") or 0)))
    live = [r for r in rows if r.get("source") == "nse"]
    if live:
        oi_note = "Verify OI figures on your broker terminal before acting."
    else:
        oi_note = (
            "The exchange OI snapshot did not load (NSE blocks datacenter IPs often), "
            "so this board stays empty rather than showing invented OI."
        )
    payload = {
        "generatedAt": _now_iso(),
        "indices": indices,
        "stocks": stocks,
        "pcr": _pcr_rows(),
        "cached": False,
        "notes": [
            "Open interest and basis come from the NSE futures snapshot when the exchange answers.",
            oi_note,
        ],
        "education": _FO_EDUCATION,
    }
    return _store(key, payload)