"""Paper F&O strategy performance — the learner's own track record.

FIFO-matches completed paper option/future orders into round trips, then
reports what an algo platform would show for a deployed strategy: realized
P&L, win rate, average win/loss, win-day share, max drawdown on the
cumulative curve, and the count of still-open positions.

Open-position mark-to-market lives in the portfolio screen (PaperFoMark on
the client marks options from the underlying with the saved IV). This report
deliberately covers REALIZED results only — it never invents a mark.
"""
from __future__ import annotations

import logging
import re
from collections import defaultdict
from datetime import datetime, timezone
from typing import Any, Dict, List

from sqlalchemy.orm import Session

logger = logging.getLogger(__name__)

_MONTHS = (
    "JAN", "FEB", "MAR", "APR", "MAY", "JUN",
    "JUL", "AUG", "SEP", "OCT", "NOV", "DEC",
)
# Exchange form (RELIANCE26JAN1600CE / NIFTY26D1524500CE / NIFTY26DECFUT),
# legacy day-stamped form (NIFTY24SEPCE25000 / NIFTY09OCTFUT), and the old
# board form (INFY-24NOV26-FUT) all count as F&O paper positions.
_FO_PATTERNS = (
    re.compile(r"^[A-Z0-9]+\d{2}(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)\d*(FUT|CE|PE)\d*$"),
    re.compile(r"^[A-Z0-9]+\d{2}[1-9OND]\d{2}\d+(CE|PE)$"),
    re.compile(r"^[A-Z0-9]+-\d{2}[A-Z]{3}\d{2}-FUT$"),
)
_PAPER_FO_TAGS = {"paper-option", "paper-future"}


def is_fno_symbol(symbol: str) -> bool:
    raw = (symbol or "").strip().upper()
    if not raw:
        return False
    if any(p.match(raw) for p in _FO_PATTERNS):
        return True
    # "NIFTY26DECFUT" has no day digits — year directly before the month.
    m = re.match(r"^([A-Z0-9]+?)(\d{2})(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)FUT$", raw)
    if m and int(m.group(2)) >= 20:
        return True
    return raw.endswith("-FUT")


def _fo_orders(db: Session, user_id: int) -> List[Dict[str, Any]]:
    from ..database.db import OrderModel

    rows = (
        db.query(OrderModel)
        .filter(OrderModel.user_id == user_id, OrderModel.status == "COMPLETED")
        .order_by(OrderModel.created_at.asc())
        .all()
    )
    out: List[Dict[str, Any]] = []
    for r in rows:
        tag = str(r.tag or "").lower()
        if tag not in _PAPER_FO_TAGS and not is_fno_symbol(r.symbol):
            continue
        qty = int(r.quantity or 0)
        price = float(r.price or 0.0)
        if qty <= 0 or price <= 0:
            continue
        side = str(r.side or "").strip().upper()
        when = r.created_at
        out.append(
            {
                "symbol": str(r.symbol or "").strip().upper(),
                "side": side,
                "qty": qty,
                "price": price,
                # created_at is naive-UTC in the DB.
                "ts": when.replace(tzinfo=timezone.utc) if when else None,
            }
        )
    return out


def _fifo_round_trips(orders: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """Pair signed lots FIFO per symbol. Returns one row per closed exit."""
    queues: Dict[str, List[Dict[str, Any]]] = defaultdict(list)
    trades: List[Dict[str, Any]] = []
    for o in orders:
        symbol = o["symbol"]
        signed = o["qty"] if o["side"] == "BUY" else -o["qty"]
        queue = queues[symbol]
        remaining = signed
        while remaining != 0 and queue:
            head = queue[0]
            # Opposite sign → this order closes part of the open lot.
            if (head["signed"] > 0) != (remaining > 0):
                take = min(abs(head["signed"]), abs(remaining))
                direction = 1 if head["signed"] > 0 else -1
                pnl = (o["price"] - head["price"]) * take * direction
                trades.append(
                    {
                        "symbol": symbol,
                        "qty": take,
                        "entryPrice": head["price"],
                        "exitPrice": o["price"],
                        "pnl": round(pnl, 2),
                        "openedAt": head["ts"],
                        "closedAt": o["ts"],
                        "direction": "LONG" if direction > 0 else "SHORT",
                    }
                )
                head["signed"] -= take * direction
                remaining += take * direction
                if head["signed"] == 0:
                    queue.pop(0)
            else:
                break
        if remaining != 0:
            queue.append({"signed": remaining, "price": o["price"], "ts": o["ts"]})
    return trades


def _max_drawdown(curve: List[float]) -> float:
    peak = 0.0
    dd = 0.0
    for value in curve:
        peak = max(peak, value)
        dd = min(dd, value - peak)
    return round(dd, 2)


def build_fo_performance(db: Session, user_id: int) -> Dict[str, Any]:
    orders = _fo_orders(db, user_id)
    trades = _fifo_round_trips(orders)

    wins = [t for t in trades if t["pnl"] > 0]
    losses = [t for t in trades if t["pnl"] <= 0]
    total_realized = round(sum(t["pnl"] for t in trades), 2)

    by_day: Dict[str, float] = defaultdict(float)
    for t in trades:
        day = t["closedAt"].astimezone(timezone.utc).date().isoformat() if t["closedAt"] else "unknown"
        by_day[day] += t["pnl"]
    running = 0.0
    curve: List[Dict[str, Any]] = []
    for day in sorted(by_day):
        running += by_day[day]
        curve.append({"date": day, "realized": round(by_day[day], 2), "cumulative": round(running, 2)})

    def _iso(ts: Any) -> Optional[str]:
        return ts.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ") if ts else None

    recent = [
        {**t, "openedAt": _iso(t["openedAt"]), "closedAt": _iso(t["closedAt"])}
        for t in trades[-10:][::-1]
    ]

    trading_days = [d for d in by_day if d != "unknown"]
    win_days = [d for d in trading_days if by_day[d] > 0]

    open_symbols: Dict[str, int] = defaultdict(int)
    for o in orders:
        open_symbols[o["symbol"]] += o["qty"] if o["side"] == "BUY" else -o["qty"]
    open_positions = {s: q for s, q in open_symbols.items() if q != 0}

    avg_win = round(sum(t["pnl"] for t in wins) / len(wins), 2) if wins else 0.0
    avg_loss = round(sum(t["pnl"] for t in losses) / len(losses), 2) if losses else 0.0
    win_rate = round(100.0 * len(wins) / len(trades), 1) if trades else 0.0
    win_days_pct = round(100.0 * len(win_days) / len(trading_days), 1) if trading_days else None

    if trades:
        notes = [
            "Realized P&L only — FIFO-matched paper option and future fills. Open positions are marked in Portfolio → F&O.",
            "A track record this short is luck-prone; judge a strategy on 30+ closed trades, not five.",
        ]
    else:
        notes = [
            "No closed paper F&O round trips yet. Book a paper option or future, then close it, to start your track record.",
        ]

    return {
        "generatedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "trades": len(trades),
        "wins": len(wins),
        "losses": len(losses),
        "winRatePct": win_rate,
        "realized": total_realized,
        "avgWin": avg_win,
        "avgLoss": avg_loss,
        "maxDrawdown": _max_drawdown([point["cumulative"] for point in curve]),
        "winDaysPct": win_days_pct,
        "openPositions": len(open_positions),
        "curve": curve,
        "recentTrades": recent,
        "notes": notes,
    }