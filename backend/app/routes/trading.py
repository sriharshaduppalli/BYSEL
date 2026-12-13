"""
Trading operations - uses real market data from Yahoo Finance
for prices, with local SQLite for portfolio/orders/alerts.
Enforces market hours and wallet balance checks.
"""

from datetime import datetime, time
from typing import Iterable
import hashlib
import re
import pytz
from uuid import uuid4
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session
from ..database.db import (
    HoldingModel,
    OrderModel,
    AlertModel,
    WalletModel,
    TriggerOrderModel,
)
from ..models.schemas import Order, OrderResponse, Holding, Wallet, WalletResponse, MarketStatus
from ..fo_contracts import nse_future_symbol, nse_option_symbol
from ..market_data import fetch_quote, last_known_print

import logging

logger = logging.getLogger(__name__)

IST = pytz.timezone("Asia/Kolkata")
ORDER_STATUS_TRANSITIONS: dict[str, set[str]] = {
    "PENDING": {"COMPLETED", "REJECTED", "TRIGGER_EXECUTED", "CANCELLED"},
    "COMPLETED": set(),
    "REJECTED": set(),
    "TRIGGER_EXECUTED": set(),
    "CANCELLED": set(),
}
TRIGGER_STATUS_TRANSITIONS: dict[str, set[str]] = {
    "PENDING": {"EXECUTED", "FAILED", "CANCELLED"},
    "EXECUTED": set(),
    "FAILED": set(),
    "CANCELLED": set(),
}
ORDER_TRANSITION_ERROR_CODE = "INVALID_ORDER_TRANSITION"
TRIGGER_TRANSITION_ERROR_CODE = "INVALID_TRIGGER_TRANSITION"
MAX_IDEMPOTENCY_KEY_LENGTH = 128
TRADING_WALLET_USER_ID = 0
# Every new paper wallet starts funded. Measured 1-lot requirements today: NIFTY
# option ~Rs 29k, NIFTY futures margin ~Rs 1.86L, BANKNIFTY futures ~Rs 2.9L. At
# Rs 0 (the previous default) a user who skipped onboarding could not book
# anything, and the F&O screens dead-ended on "Insufficient funds".
DEFAULT_TRADING_WALLET_BALANCE = 500_000.0


class LifecycleTransitionError(ValueError):
    def __init__(self, *, entity: str, current_status: str, next_status: str, error_code: str) -> None:
        self.entity = entity
        self.current_status = current_status
        self.next_status = next_status
        self.error_code = error_code
        super().__init__(f"Invalid {entity} transition from {current_status} to {next_status}")

# NSE market holidays 2026 (approximate - major holidays)
NSE_HOLIDAYS_2026 = {
    "2026-01-26",  # Republic Day
    "2026-03-10",  # Maha Shivaratri
    "2026-03-17",  # Holi
    "2026-03-30",  # Id-Ul-Fitr (Ramadan)
    "2026-04-02",  # Thursday before Good Friday
    "2026-04-03",  # Good Friday
    "2026-04-06",  # Shri Ram Navami
    "2026-04-14",  # Dr. Ambedkar Jayanti
    "2026-05-01",  # Maharashtra Day
    "2026-06-05",  # Eid ul-Adha (Bakrid)
    "2026-07-06",  # Muharram
    "2026-08-15",  # Independence Day
    "2026-08-18",  # Parsi New Year
    "2026-09-04",  # Milad-un-Nabi
    "2026-10-02",  # Mahatma Gandhi Jayanti
    "2026-10-20",  # Dussehra
    "2026-11-09",  # Diwali (Laxmi Pujan)
    "2026-11-10",  # Diwali Balipratipada
    "2026-11-27",  # Guru Nanak Jayanti
    "2026-12-25",  # Christmas
}


def _normalize_order_payload(order: Order, idempotency_key: str | None = None) -> Order:
    """Normalize order payload for deterministic processing."""
    symbol = (order.symbol or "").strip().upper()
    side = (order.side or "").strip().upper()
    resolved_key = (idempotency_key or order.idempotencyKey or "").strip() or None
    return Order(
        symbol=symbol,
        qty=order.qty,
        side=side,
        orderType=getattr(order, "orderType", "MARKET"),
        validity=getattr(order, "validity", "DAY"),
        limitPrice=getattr(order, "limitPrice", None),
        triggerPrice=getattr(order, "triggerPrice", None),
        tag=getattr(order, "tag", None),
        idempotencyKey=resolved_key,
    )


def _build_request_fingerprint(order: Order) -> str:
    payload = "|".join(
        [
            (order.symbol or "").strip().upper(),
            _normalize_side(order.side),
            str(int(order.qty)),
            _normalize_order_type(getattr(order, "orderType", "MARKET")),
            _normalize_validity(getattr(order, "validity", "DAY")),
            (
                f"{float(getattr(order, 'limitPrice', None)):.4f}"
                if getattr(order, "limitPrice", None) is not None
                else ""
            ),
            (
                f"{float(getattr(order, 'triggerPrice', None)):.4f}"
                if getattr(order, "triggerPrice", None) is not None
                else ""
            ),
            (getattr(order, "tag", None) or "").strip(),
        ]
    )
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def _latest_order_by_idempotency_key(db: Session, user_id: int, idempotency_key: str) -> OrderModel | None:
    return (
        db.query(OrderModel)
        .filter(
            OrderModel.user_id == user_id,
            OrderModel.idempotency_key == idempotency_key,
        )
        .order_by(OrderModel.id.desc())
        .first()
    )


def _is_same_idempotent_payload(existing: OrderModel, order: Order, fingerprint: str | None = None) -> bool:
    existing_fingerprint = (existing.request_fingerprint or "").strip()
    if existing_fingerprint:
        expected = fingerprint or _build_request_fingerprint(order)
        return existing_fingerprint == expected

    # Backward compatibility for older rows that do not carry fingerprints.
    return (
        (existing.symbol or "").strip().upper() == order.symbol
        and int(existing.quantity or 0) == int(order.qty)
        and (existing.side or "").strip().upper() == order.side
    )


def _idempotency_reused_response(order: Order, existing: OrderModel, fallback_trace_id: str) -> OrderResponse:
    return OrderResponse(
        status="error",
        order=order,
        message="Idempotency key already used with a different order payload",
        orderId=existing.id,
        orderStatus=existing.status,
        traceId=existing.trace_id or fallback_trace_id,
        idempotencyKey=existing.idempotency_key,
        errorCode="IDEMPOTENCY_KEY_REUSED",
        isDuplicate=False,
    )


def _duplicate_order_response(order: Order, existing: OrderModel, fallback_trace_id: str) -> OrderResponse:
    return OrderResponse(
        status="ok",
        order=order,
        message="Duplicate order request acknowledged. Returning existing execution result.",
        orderId=existing.id,
        executedPrice=round(existing.price or 0.0, 2),
        total=round(existing.total or 0.0, 2),
        orderStatus=existing.status,
        traceId=existing.trace_id or fallback_trace_id,
        idempotencyKey=existing.idempotency_key,
        isDuplicate=True,
    )


def _transition_order_status(order_db: OrderModel, next_status: str) -> None:
    current_status = (order_db.status or "PENDING").upper()
    target_status = next_status.upper()
    allowed = ORDER_STATUS_TRANSITIONS.get(current_status, set())
    if target_status not in allowed:
        raise LifecycleTransitionError(
            entity="order",
            current_status=current_status,
            next_status=target_status,
            error_code=ORDER_TRANSITION_ERROR_CODE,
        )
    order_db.status = target_status


def _transition_trigger_status(trigger_db: TriggerOrderModel, next_status: str) -> None:
    current_status = (trigger_db.status or "PENDING").upper()
    target_status = next_status.upper()
    allowed = TRIGGER_STATUS_TRANSITIONS.get(current_status, set())
    if target_status not in allowed:
        raise LifecycleTransitionError(
            entity="trigger",
            current_status=current_status,
            next_status=target_status,
            error_code=TRIGGER_TRANSITION_ERROR_CODE,
        )
    trigger_db.status = target_status


def is_market_open() -> MarketStatus:
    """NSE/BSE open flag for UI — 9:15 IST through latest equity close (15:40 from 3 Aug 2026)."""
    from ..market_session import (
        CASH_OPEN,
        closed_after_hours_message,
        next_close_label,
        open_message,
        session_close_for_status,
    )

    now_ist = datetime.now(IST)
    today_str = now_ist.strftime("%Y-%m-%d")
    weekday = now_ist.weekday()  # 0=Monday, 6=Sunday
    market_close = session_close_for_status(now_ist.date())

    if weekday >= 5:  # Saturday or Sunday
        days_until_monday = 7 - weekday
        from datetime import timedelta
        next_open_date = now_ist.date() + timedelta(days=days_until_monday)
        return MarketStatus(
            isOpen=False,
            message="Market closed - Weekend",
            nextOpen=f"{next_open_date} 09:15 IST",
        )

    if today_str in NSE_HOLIDAYS_2026:
        return MarketStatus(
            isOpen=False,
            message="Market closed - Holiday",
            nextOpen="Next trading day 09:15 IST",
        )

    current_time = now_ist.time()
    if current_time < CASH_OPEN:
        return MarketStatus(
            isOpen=False,
            message="Market opens at 9:15 AM IST",
            nextOpen=f"{today_str} 09:15 IST",
            nextClose=next_close_label(today_str, now_ist.date()),
        )
    elif current_time > market_close:
        return MarketStatus(
            isOpen=False,
            message=closed_after_hours_message(now_ist),
            nextOpen="Next trading day 09:15 IST",
        )
    else:
        return MarketStatus(
            isOpen=True,
            message=open_message(now_ist),
            nextClose=next_close_label(today_str, now_ist.date()),
        )


def _normalize_side(value: str) -> str:
    side = (value or "").strip().upper()
    if side not in {"BUY", "SELL"}:
        raise ValueError("side must be BUY or SELL")
    return side


def _normalize_order_type(value: str | None) -> str:
    token = (value or "MARKET").strip().upper()
    if token not in {"MARKET", "LIMIT", "SL", "SLM"}:
        raise ValueError("orderType must be one of MARKET, LIMIT, SL, SLM")
    return token


def _normalize_validity(value: str | None) -> str:
    token = (value or "DAY").strip().upper()
    if token not in {"DAY", "IOC", "GTC"}:
        raise ValueError("validity must be one of DAY, IOC, GTC")
    return token


def _wallet_for_user(db: Session, user_id: int) -> WalletModel:
    wallet = db.query(WalletModel).filter(WalletModel.user_id == user_id).first()
    if not wallet:
        wallet = WalletModel(user_id=user_id, balance=DEFAULT_TRADING_WALLET_BALANCE)
        db.add(wallet)
        db.commit()
        db.refresh(wallet)
    return wallet


def _should_trigger(order: Order, live_price: float) -> bool:
    side = _normalize_side(order.side)
    order_type = _normalize_order_type(getattr(order, "orderType", "MARKET"))
    limit_price = getattr(order, "limitPrice", None)
    trigger_price = getattr(order, "triggerPrice", None)

    if order_type == "MARKET":
        return True

    if order_type == "LIMIT":
        if limit_price is None:
            return False
        if side == "BUY":
            return live_price <= float(limit_price)
        return live_price >= float(limit_price)

    if order_type in {"SL", "SLM"}:
        if trigger_price is None:
            return False
        if side == "BUY":
            return live_price >= float(trigger_price)
        return live_price <= float(trigger_price)

    return False


def _execution_price(order: Order, live_price: float) -> float:
    order_type = _normalize_order_type(getattr(order, "orderType", "MARKET"))
    limit_price = getattr(order, "limitPrice", None)

    if order_type == "LIMIT" and limit_price is not None:
        return float(limit_price)
    return float(live_price)


def build_pretrade_signal(
    order: Order,
    live_price: float,
    wallet_balance: float,
    market_open: bool,
) -> dict:
    side = _normalize_side(order.side)
    order_type = _normalize_order_type(getattr(order, "orderType", "MARKET"))
    validity = _normalize_validity(getattr(order, "validity", "DAY"))

    notional = float(order.qty) * float(_execution_price(order, live_price))
    flags: list[str] = []
    guidance: list[str] = []

    if not market_open:
        flags.append("Market is currently closed")
    if order.qty <= 0:
        flags.append("Quantity must be greater than zero")
    if side == "BUY" and wallet_balance < notional:
        flags.append("Insufficient wallet for projected debit")
    if order_type in {"LIMIT", "SL", "SLM"} and validity == "IOC":
        guidance.append("IOC on trigger/limit can cancel quickly if price does not match")
    if notional >= 200_000:
        flags.append("High notional exposure")
    if order_type == "MARKET":
        guidance.append("Market order prioritizes execution over price certainty")
    elif order_type == "LIMIT":
        guidance.append("Limit order protects entry/exit price")
    else:
        guidance.append("Stop orders are useful for breakout/risk-control workflows")

    if any("Quantity" in item for item in flags):
        verdict = "BLOCK"
        confidence = 92
    elif flags:
        verdict = "CAUTION"
        confidence = 72
    else:
        verdict = "GO"
        confidence = 81

    return {
        "verdict": verdict,
        "confidence": confidence,
        "flags": flags,
        "guidance": guidance,
    }


def estimate_paper_charges(side: str, trade_value: float) -> dict:
    """Teaching estimate of what a cash-equity delivery fill costs in India.

    Rates are typical published discount-broker numbers, not any one broker's
    tariff: brokerage 0.03% capped at ₹20, STT 0.1% on delivery both sides,
    exchange transaction fee, SEBI fee, 18% GST on the service parts, and
    0.015% stamp duty on the buy side. Paper fills charge these so the P&L a
    learner sees is the P&L a real delivery trade would show.
    """
    side = _normalize_side(side)
    value = max(0.0, float(trade_value))
    brokerage = min(value * 0.0003, 20.0)
    stt = value * 0.001
    exchange_fee = value * 0.0000297
    sebi_fee = value * 0.000001
    gst = (brokerage + exchange_fee + sebi_fee) * 0.18
    stamp_duty = value * 0.00015 if side == "BUY" else 0.0
    total = brokerage + stt + exchange_fee + sebi_fee + gst + stamp_duty
    return {
        "brokerage": round(brokerage, 2),
        "stt": round(stt, 2),
        "exchangeFee": round(exchange_fee, 2),
        "sebiFee": round(sebi_fee, 2),
        "gst": round(gst, 2),
        "stampDuty": round(stamp_duty, 2),
        "totalCharges": round(total, 2),
    }


def charges_note(charges: dict) -> str:
    parts = [f"brokerage ₹{charges['brokerage']:.2f}", f"STT ₹{charges['stt']:.2f}"]
    if charges.get("stampDuty", 0.0) > 0:
        parts.append(f"stamp ₹{charges['stampDuty']:.2f}")
    parts.append(f"GST+fees ₹{charges['gst'] + charges['exchangeFee'] + charges['sebiFee']:.2f}")
    return f"Charges ₹{charges['totalCharges']:.2f} ({', '.join(parts)})"


def build_pretrade_estimate(
    order: Order,
    live_price: float,
    wallet_balance: float,
    market_open: bool,
    bid: float | None = None,
    ask: float | None = None,
) -> dict:
    side = _normalize_side(order.side)
    order_type = _normalize_order_type(getattr(order, "orderType", "MARKET"))
    execution_price = float(_execution_price(order, live_price))
    qty = int(order.qty)

    trade_value = float(qty) * execution_price
    charges = estimate_paper_charges(side, trade_value)
    brokerage = charges["brokerage"]
    exchange_fee = charges["exchangeFee"]
    gst = charges["gst"]
    stamp_duty = charges["stampDuty"]
    total_charges = charges["totalCharges"]
    net_amount = trade_value + total_charges if side == "BUY" else trade_value - total_charges

    wallet_utilization_pct = (
        ((net_amount / wallet_balance) * 100.0)
        if side == "BUY" and wallet_balance > 0
        else 0.0
    )
    can_afford = side != "BUY" or wallet_balance >= net_amount

    if trade_value >= 300_000 or qty >= 350:
        impact_tag = "High impact"
    elif trade_value >= 120_000 or qty >= 150:
        impact_tag = "Medium impact"
    else:
        impact_tag = "Low impact"

    warnings: list[str] = []
    if not market_open:
        warnings.append("Market is currently closed")
    if qty <= 0:
        warnings.append("Quantity must be greater than zero")
    if side == "BUY" and not can_afford:
        deficit = max(0.0, net_amount - wallet_balance)
        warnings.append(f"Insufficient funds. Need ₹{deficit:.2f} more")

    if order_type == "LIMIT":
        limit_price = getattr(order, "limitPrice", None)
        if limit_price is None or float(limit_price) <= 0:
            warnings.append("Limit price must be greater than zero")
        elif live_price > 0:
            gap_pct = abs(((float(limit_price) - float(live_price)) / float(live_price)) * 100.0)
            if gap_pct > 3.0:
                warnings.append(f"Limit is {gap_pct:.2f}% away from market price")

    if bid is not None and ask is not None and live_price > 0:
        spread_pct = ((float(ask) - float(bid)) / float(live_price)) * 100.0
        if spread_pct >= 0.45:
            warnings.append("Wide spread detected. Consider limit order for better execution control")

    return {
        "symbol": order.symbol,
        "side": side,
        "qty": qty,
        "orderType": order_type,
        "executionPrice": round(execution_price, 2),
        "livePrice": round(float(live_price), 2),
        "tradeValue": round(trade_value, 2),
        "charges": {
            "brokerage": round(brokerage, 2),
            "stt": charges["stt"],
            "exchangeFee": round(exchange_fee, 2),
            "sebiFee": charges["sebiFee"],
            "gst": round(gst, 2),
            "stampDuty": round(stamp_duty, 2),
            "totalCharges": round(total_charges, 2),
        },
        "netAmount": round(net_amount, 2),
        "walletBalance": round(float(wallet_balance), 2),
        "walletUtilizationPct": round(wallet_utilization_pct, 2),
        "canAfford": can_afford,
        "impactTag": impact_tag,
        "warnings": warnings,
    }



def get_wallet(db: Session, user_id: int) -> Wallet:
    """Cash/credits only. Never fetches Yahoo quotes."""
    wallet = _wallet_for_user(db, user_id)
    return Wallet(balance=round(wallet.balance, 2))



def add_funds(db: Session, user_id: int, amount: float) -> WalletResponse:
    """Add funds to a user's wallet."""
    if amount <= 0:
        return WalletResponse(status="error", balance=0, message="Amount must be positive")

    wallet = _wallet_for_user(db, user_id)
    wallet.balance += amount
    db.commit()
    db.refresh(wallet)

    return WalletResponse(
        status="ok",
        balance=round(wallet.balance, 2),
        message=f"Added ₹{amount:.2f}. New balance: ₹{wallet.balance:.2f}"
    )



def withdraw_funds(db: Session, user_id: int, amount: float) -> WalletResponse:
    """Withdraw funds from a user's wallet."""
    if amount <= 0:
        return WalletResponse(status="error", balance=0, message="Amount must be positive")

    wallet = _wallet_for_user(db, user_id)
    if not wallet or wallet.balance < amount:
        current = round(wallet.balance, 2) if wallet else 0
        return WalletResponse(
            status="error",
            balance=current,
            message=f"Insufficient balance. Available: ₹{current:.2f}"
        )

    wallet.balance -= amount
    db.commit()
    db.refresh(wallet)

    return WalletResponse(
        status="ok",
        balance=round(wallet.balance, 2),
        message=f"Withdrew ₹{amount:.2f}. Remaining: ₹{wallet.balance:.2f}"
    )


def get_holdings(db: Session, user_id: int = 1) -> list[Holding]:
    """Get all holdings with live prices for a specific user.

    Uses one batched quote fetch. Never falls back to N serial Yahoo calls
    (that path caused portfolio HTTP 500 / gateway timeouts under load).
    """
    holdings_db = db.query(HoldingModel).filter(HoldingModel.user_id == user_id).all()
    if not holdings_db:
        return []

    symbols = [h.symbol for h in holdings_db if h.symbol]
    live_by_symbol: dict[str, float] = {}
    try:
        from ..market_data import fetch_quotes, _safe_number
        for quote in fetch_quotes(symbols) or []:
            sym = str(quote.get("symbol") or "").upper()
            last = _safe_number(quote.get("last"), 0.0)
            if sym and last > 0:
                live_by_symbol[sym] = last
    except Exception as exc:
        logger.warning("get_holdings quote batch failed user_id=%s reason=%s", user_id, exc)
        live_by_symbol = {}

    holdings = []
    for h in holdings_db:
        live_price = live_by_symbol.get(h.symbol.upper()) or (
            h.last_price if h.last_price and h.last_price > 0 else 0.0
        )
        # Prefer last known DB price over another network hop when batch missed a symbol.
        if live_price <= 0:
            live_price = h.last_price or 0.0

        h.last_price = live_price
        h.pnl = round((live_price - h.avg_price) * h.quantity, 2)

        holdings.append(Holding(
            symbol=h.symbol,
            qty=h.quantity,
            avgPrice=round(h.avg_price, 2),
            last=round(live_price, 2),
            pnl=round(h.pnl, 2)
        ))
    try:
        db.commit()
    except Exception:
        db.rollback()
    return holdings


def get_holding(db: Session, symbol: str, user_id: int = 1) -> Holding | None:
    """Get a single holding by symbol with live price for a specific user."""
    h = db.query(HoldingModel).filter(HoldingModel.symbol == symbol, HoldingModel.user_id == user_id).first()
    if not h:
        return None

    live_quote = fetch_quote(symbol)
    live_price = live_quote["last"] if live_quote["last"] > 0 else h.last_price
    h.last_price = live_price
    h.pnl = round((live_price - h.avg_price) * h.quantity, 2)
    db.commit()

    return Holding(
        symbol=h.symbol,
        qty=h.quantity,
        avgPrice=round(h.avg_price, 2),
        last=round(live_price, 2),
        pnl=round(h.pnl, 2)
    )


def _execute_order_at_price(
    db: Session,
    order: Order,
    execution_price: float,
    user_id: int = 1,
    basket_id: int | None = None,
    status: str = "COMPLETED",
    idempotency_key: str | None = None,
    trace_id: str | None = None,
    after_hours_paper: bool = False,
    fill_kind: str | None = None,
    session_phase: str | None = None,
    margin_pct: float | None = None,
) -> tuple[OrderResponse, OrderModel]:
    normalized_order = _normalize_order_payload(order, idempotency_key=idempotency_key)
    resolved_trace_id = (trace_id or f"trc-{uuid4().hex[:16]}").strip()
    side = _normalize_side(normalized_order.side)
    order_type = _normalize_order_type(getattr(normalized_order, "orderType", "MARKET"))
    validity = _normalize_validity(getattr(normalized_order, "validity", "DAY"))
    execution_price = float(execution_price)
    if execution_price <= 0:
        raise ValueError("execution_price must be positive")

    wallet = _wallet_for_user(db, user_id)
    existing = db.query(HoldingModel).filter(
        HoldingModel.symbol == normalized_order.symbol,
        HoldingModel.user_id == user_id,
    ).first()

    trade_value = execution_price * normalized_order.qty
    # Derivatives are margined, not paid in full. For a futures contract the
    # learner must post a fraction of notional (SPAN+exposure ballpark), which is
    # the whole point of leverage. Charging full notional made a single NIFTY lot
    # cost ₹16.9L instead of the ₹3.7L the ticket preview showed.
    is_margined = margin_pct is not None and 0 < margin_pct < 1
    capital_at_risk = round(trade_value * margin_pct, 2) if is_margined else trade_value
    charges = estimate_paper_charges(side, trade_value)
    total_charges = float(charges["totalCharges"])

    if side == "BUY":
        order_cost = capital_at_risk + total_charges
        if wallet.balance < order_cost:
            response = OrderResponse(
                status="error",
                order=normalized_order,
                message=(
                    f"Insufficient funds. Need ₹{order_cost:.2f} including "
                    f"₹{total_charges:.2f} charges but wallet has ₹{wallet.balance:.2f}"
                ),
                traceId=resolved_trace_id,
                idempotencyKey=normalized_order.idempotencyKey,
                errorCode="INSUFFICIENT_FUNDS",
            )
            failed_order = OrderModel(
                user_id=user_id,
                symbol=normalized_order.symbol,
                quantity=normalized_order.qty,
                side=side,
                order_type=order_type,
                validity=validity,
                limit_price=getattr(normalized_order, "limitPrice", None),
                trigger_price=getattr(normalized_order, "triggerPrice", None),
                basket_id=basket_id,
                tag=getattr(normalized_order, "tag", None),
                price=execution_price,
                total=round(order_cost, 2),
                status="REJECTED",
                idempotency_key=normalized_order.idempotencyKey,
                request_fingerprint=_build_request_fingerprint(normalized_order),
                trace_id=resolved_trace_id,
            )
            db.add(failed_order)
            db.commit()
            db.refresh(failed_order)
            return response, failed_order

        wallet.balance -= order_cost
        if existing:
            total_cost = (existing.avg_price * existing.quantity) + (execution_price * normalized_order.qty)
            existing.quantity += normalized_order.qty
            existing.avg_price = round(total_cost / existing.quantity, 2)
            existing.last_price = execution_price
            existing.pnl = round((execution_price - existing.avg_price) * existing.quantity, 2)
        else:
            db.add(
                HoldingModel(
                    user_id=user_id,
                    symbol=normalized_order.symbol,
                    quantity=normalized_order.qty,
                    avg_price=execution_price,
                    last_price=execution_price,
                    pnl=0.0,
                )
            )
    else:
        if not existing or existing.quantity < normalized_order.qty:
            response = OrderResponse(
                status="error",
                order=normalized_order,
                message=f"Insufficient holdings: have {existing.quantity if existing else 0}, trying to sell {normalized_order.qty}",
                traceId=resolved_trace_id,
                idempotencyKey=normalized_order.idempotencyKey,
                errorCode="INSUFFICIENT_HOLDINGS",
            )
            failed_order = OrderModel(
                user_id=user_id,
                symbol=normalized_order.symbol,
                quantity=normalized_order.qty,
                side=side,
                order_type=order_type,
                validity=validity,
                limit_price=getattr(normalized_order, "limitPrice", None),
                trigger_price=getattr(normalized_order, "triggerPrice", None),
                basket_id=basket_id,
                tag=getattr(normalized_order, "tag", None),
                price=execution_price,
                total=round(execution_price * normalized_order.qty, 2),
                status="REJECTED",
                idempotency_key=normalized_order.idempotencyKey,
                request_fingerprint=_build_request_fingerprint(normalized_order),
                trace_id=resolved_trace_id,
            )
            db.add(failed_order)
            db.commit()
            db.refresh(failed_order)
            return response, failed_order

        # Selling a margined contract returns the posted margin PLUS the realised
        # move. Crediting full notional would mint cash; crediting only margin
        # would silently swallow every gain and loss.
        if is_margined:
            entry = float(existing.avg_price) if existing is not None else execution_price
            # Release the margin that was actually posted at entry, not a margin
            # recomputed at the exit price (which would inflate on a winning exit).
            released_margin = round(entry * normalized_order.qty * margin_pct, 2)
            realised = (execution_price - entry) * normalized_order.qty
            sale_proceeds = released_margin + realised - total_charges
        else:
            sale_proceeds = trade_value - total_charges
        wallet.balance += sale_proceeds
        existing.quantity -= normalized_order.qty
        existing.last_price = execution_price
        if existing.quantity == 0:
            db.delete(existing)
        else:
            existing.pnl = round((execution_price - existing.avg_price) * existing.quantity, 2)

    order_db = OrderModel(
        user_id=user_id,
        symbol=normalized_order.symbol,
        quantity=normalized_order.qty,
        side=side,
        order_type=order_type,
        validity=validity,
        limit_price=getattr(normalized_order, "limitPrice", None),
        trigger_price=getattr(normalized_order, "triggerPrice", None),
        basket_id=basket_id,
        tag=getattr(normalized_order, "tag", None),
        price=execution_price,
        total=round(trade_value, 2),
        charges=round(total_charges, 2),
        status="PENDING",
        idempotency_key=normalized_order.idempotencyKey,
        request_fingerprint=_build_request_fingerprint(normalized_order),
        trace_id=resolved_trace_id,
    )
    db.add(order_db)
    _transition_order_status(order_db, status.upper())
    db.commit()
    db.refresh(order_db)

    logger.info(
        "Order executed trace_id=%s: %s %sx %s @ ₹%.2f | Wallet: ₹%.2f | user=%s",
        resolved_trace_id,
        side,
        normalized_order.qty,
        normalized_order.symbol,
        execution_price,
        wallet.balance,
        user_id,
    )

    fill_note = ""
    resolved_fill_kind = fill_kind or ("last_session" if after_hours_paper else "live")
    if after_hours_paper:
        fill_note = " | Paper fill at last session print (market closed — not a live tape print)"
    return (
        OrderResponse(
            status="ok",
            order=normalized_order,
            message=(
                f"{side} {normalized_order.qty} shares of {normalized_order.symbol} "
                f"@ ₹{execution_price:.2f} = ₹{trade_value:.2f} "
                f"| {charges_note(charges)} "
                f"| Balance: ₹{wallet.balance:.2f}{fill_note}"
            ),
            orderId=order_db.id,
            executedPrice=round(order_db.price or 0.0, 2),
            total=round(order_db.total or 0.0, 2),
            charges=round(total_charges, 2),
            netAmount=round(trade_value + total_charges if side == "BUY" else trade_value - total_charges, 2),
            chargesNote=charges_note(charges),
            orderStatus=order_db.status,
            traceId=resolved_trace_id,
            idempotencyKey=normalized_order.idempotencyKey,
            isDuplicate=False,
            fillKind=resolved_fill_kind,
            sessionPhase=session_phase,
        ),
        order_db,
    )


def _create_trigger_entry(db: Session, order: Order, user_id: int = 1) -> TriggerOrderModel:
    trigger = TriggerOrderModel(
        user_id=user_id,
        symbol=order.symbol,
        quantity=order.qty,
        side=_normalize_side(order.side),
        order_type=_normalize_order_type(getattr(order, "orderType", "LIMIT")),
        validity=_normalize_validity(getattr(order, "validity", "GTC")),
        limit_price=getattr(order, "limitPrice", None),
        trigger_price=getattr(order, "triggerPrice", None),
        status="PENDING",
        tag=getattr(order, "tag", None),
    )
    db.add(trigger)
    db.commit()
    db.refresh(trigger)
    return trigger


def evaluate_pending_triggers(
    db: Session,
    user_id: int | None = None,
    symbols: Iterable[str] | None = None,
) -> list[dict]:
    query = db.query(TriggerOrderModel).filter(TriggerOrderModel.status == "PENDING")
    if user_id is not None:
        query = query.filter(TriggerOrderModel.user_id == user_id)

    pending = query.order_by(TriggerOrderModel.created_at.asc()).all()
    symbol_filter = {symbol.strip().upper() for symbol in (symbols or []) if symbol and symbol.strip()}

    results: list[dict] = []
    for entry in pending:
        if symbol_filter and entry.symbol.upper() not in symbol_filter:
            continue

        quote = fetch_quote(entry.symbol)
        live_price = float(quote.get("last") or 0.0)
        if live_price <= 0:
            continue

        simulated_order = Order(
            symbol=entry.symbol,
            qty=entry.quantity,
            side=entry.side,
            orderType=entry.order_type,
            validity=entry.validity,
            limitPrice=entry.limit_price,
            triggerPrice=entry.trigger_price,
            tag=entry.tag,
        )

        if _should_trigger(simulated_order, live_price):
            exec_price = _execution_price(simulated_order, live_price)
            response, order_row = _execute_order_at_price(
                db=db,
                order=simulated_order,
                execution_price=exec_price,
                user_id=entry.user_id,
                status="TRIGGER_EXECUTED",
            )
            next_status = "EXECUTED" if response.status == "ok" else "FAILED"
            _transition_trigger_status(entry, next_status)
            db.commit()
            results.append(
                {
                    "triggerId": entry.id,
                    "symbol": entry.symbol,
                    "status": entry.status,
                    "orderId": order_row.id,
                    "message": response.message,
                }
            )
        elif entry.validity == "IOC":
            _transition_trigger_status(entry, "CANCELLED")
            db.commit()
            results.append(
                {
                    "triggerId": entry.id,
                    "symbol": entry.symbol,
                    "status": entry.status,
                    "orderId": None,
                    "message": "IOC trigger not met and was cancelled",
                }
            )

    return results


def paper_option_symbol(underlying: str, expiry: str, strike: float, right: str) -> str:
    """NSE option tradingsymbol, e.g. RELIANCE26JAN1600CE.

    Monthly contracts are ROOT + YY + MMM + STRIKE + CE/PE. A NIFTY weekly
    that is not the month's last Tuesday is ROOT + YY + month-code + DD +
    STRIKE + CE/PE, e.g. NIFTY26D1524500CE. The old builder put the expiry
    day where the year belongs and CE/PE before the strike, so a January
    contract came out as RELIANCE26JANCE1600.
    """
    root = re.sub(r"[^A-Z0-9]", "", (underlying or "").strip().upper())
    if not root:
        raise ValueError("Underlying is required")
    try:
        parsed = datetime.strptime((expiry or "").strip()[:10], "%Y-%m-%d")
    except ValueError as exc:
        raise ValueError("Expiry must be YYYY-MM-DD") from exc
    # A past expiry is not a bookable contract. Without this, a learner could
    # book a 2020 expiry and get a filled paper position (verified: it reached
    # the funds check).
    if parsed.date() < datetime.utcnow().date():
        raise ValueError("Expiry has already passed")
    kind = (right or "").strip().upper()
    if kind not in {"CALL", "CE", "C", "PUT", "PE", "P"}:
        raise ValueError("Right must be CALL or PUT")
    strike_i = int(round(float(strike)))
    if strike_i <= 0:
        raise ValueError("Strike must be positive")
    return nse_option_symbol(root, parsed.date(), strike_i, kind)


def place_paper_option(
    db: Session,
    *,
    underlying: str,
    expiry: str,
    strike: float,
    right: str,
    side: str,
    premium: float,
    lots: int,
    lot_size: int,
    user_id: int,
) -> OrderResponse:
    """Book one paper option at the chain premium. Does not send an exchange order."""
    try:
        symbol = paper_option_symbol(underlying, expiry, strike, right)
        normalized_side = _normalize_side(side)
    except ValueError as exc:
        return OrderResponse(
            status="error",
            order=Order(symbol=(underlying or "").strip().upper() or "OPTION", qty=1, side="BUY"),
            message=str(exc),
            errorCode="INVALID_OPTION",
        )
    if premium <= 0:
        return OrderResponse(
            status="error",
            order=Order(symbol=symbol, qty=1, side=normalized_side),
            message="Premium must be above zero",
            errorCode="INVALID_PREMIUM",
        )
    if lots < 1 or lots > 5:
        return OrderResponse(
            status="error",
            order=Order(symbol=symbol, qty=1, side=normalized_side),
            message="Practice lots must be from 1 to 5",
            errorCode="INVALID_LOTS",
        )
    if lot_size < 1:
        return OrderResponse(
            status="error",
            order=Order(symbol=symbol, qty=1, side=normalized_side),
            message="Lot size is not available for this name",
            errorCode="INVALID_LOT",
        )
    qty = lots * lot_size
    order = Order(
        symbol=symbol,
        qty=qty,
        side=normalized_side,
        orderType="MARKET",
        tag="paper-option",
    )
    try:
        response, _ = _execute_order_at_price(
            db=db,
            order=order,
            execution_price=float(premium),
            user_id=user_id,
            fill_kind="paper_option",
            session_phase="paper",
        )
    except ValueError as exc:
        return OrderResponse(
            status="error",
            order=order,
            message=str(exc),
            errorCode="INVALID_OPTION",
        )
    if response.status == "ok":
        verb = "bought" if normalized_side == "BUY" else "sold"
        response.message = (
            f"Paper {verb} {lots} lot ({qty} units) of {symbol} "
            f"at ₹{float(premium):.2f} = ₹{float(premium) * qty:.2f}. "
            f"Practice only — not a live order. It shows under Portfolio → F&O."
        )
    return response


def paper_future_symbol(underlying: str, expiry: str) -> str:
    """NSE futures tradingsymbol, for example RELIANCE26JANFUT (year and month, no day)."""
    root = re.sub(r"[^A-Z0-9]", "", (underlying or "").strip().upper())
    if not root:
        raise ValueError("Underlying is required")
    try:
        parsed = datetime.strptime((expiry or "").strip()[:10], "%Y-%m-%d")
    except ValueError as exc:
        raise ValueError("Expiry must be YYYY-MM-DD") from exc
    if parsed.date() < datetime.utcnow().date():
        raise ValueError("Expiry has already passed")
    return nse_future_symbol(root, parsed.date())


def _write_paper_future_qty(
    db: Session,
    *,
    user_id: int,
    symbol: str,
    quantity: int,
    avg_price: float,
    last_price: float,
    existing: HoldingModel | None,
) -> None:
    """Persist a paper future, including a short stored as a negative quantity."""
    pnl = round((last_price - avg_price) * quantity, 2)
    if quantity == 0:
        if existing is not None:
            db.delete(existing)
        db.commit()
        return
    if existing is None:
        db.add(
            HoldingModel(
                user_id=user_id,
                symbol=symbol,
                quantity=quantity,
                avg_price=avg_price,
                last_price=last_price,
                pnl=pnl,
            )
        )
    else:
        existing.quantity = quantity
        existing.avg_price = avg_price
        existing.last_price = last_price
        existing.pnl = pnl
    db.commit()


def _futures_margin_pct(symbol: str, price: float, lot_size: int) -> float:
    """Margin fraction for a paper futures contract (SPAN+exposure ballpark).

    Kept in one place so the booking debit and the ticket preview cannot drift
    apart again — that drift is what made the preview say ₹3.7L while the booking
    demanded ₹16.9L.
    """
    notional = float(price) * int(lot_size or 0)
    if notional <= 0:
        return 0.15
    # Index futures carry a lower percentage than single stocks in practice.
    root = (symbol or "").strip().upper()
    base = 0.11 if root in {"NIFTY", "NIFTY50", "BANKNIFTY", "NIFTYBANK", "FINNIFTY", "MIDCPNIFTY"} else 0.15
    return round(min(0.22, max(0.10, base)), 4)


def place_paper_future(
    db: Session,
    *,
    underlying: str,
    expiry: str,
    side: str,
    price: float,
    lots: int,
    lot_size: int,
    user_id: int,
) -> OrderResponse:
    """Book one paper future at the contract last. Does not send an exchange order."""
    try:
        symbol = paper_future_symbol(underlying, expiry)
        normalized_side = _normalize_side(side)
    except ValueError as exc:
        return OrderResponse(
            status="error",
            order=Order(symbol=(underlying or "").strip().upper() or "FUTURE", qty=1, side="BUY"),
            message=str(exc),
            errorCode="INVALID_FUTURE",
        )
    if price <= 0:
        return OrderResponse(
            status="error",
            order=Order(symbol=symbol, qty=1, side=normalized_side),
            message="Futures price must be above zero",
            errorCode="INVALID_PRICE",
        )
    if lots < 1 or lots > 5:
        return OrderResponse(
            status="error",
            order=Order(symbol=symbol, qty=1, side=normalized_side),
            message="Practice lots must be from 1 to 5",
            errorCode="INVALID_LOTS",
        )
    if lot_size < 1:
        return OrderResponse(
            status="error",
            order=Order(symbol=symbol, qty=1, side=normalized_side),
            message="Lot size is not available for this name",
            errorCode="INVALID_LOT",
        )
    qty = lots * lot_size
    order = Order(
        symbol=symbol,
        qty=qty,
        side=normalized_side,
        orderType="MARKET",
        tag="paper-future",
    )
    existing = (
        db.query(HoldingModel)
        .filter(HoldingModel.symbol == symbol, HoldingModel.user_id == user_id)
        .first()
    )
    if normalized_side == "SELL" and (existing is None or existing.quantity <= 0):
        held = abs(existing.quantity) if existing is not None and existing.quantity < 0 else 0
        new_qty = held + qty
        if held > 0 and existing is not None:
            avg = ((existing.avg_price * held) + (float(price) * qty)) / new_qty
        else:
            avg = float(price)
        _write_paper_future_qty(
            db,
            user_id=user_id,
            symbol=symbol,
            quantity=-new_qty,
            avg_price=round(avg, 2),
            last_price=float(price),
            existing=existing,
        )
        return OrderResponse(
            status="ok",
            order=order,
            message=(
                f"Paper short {lots} lot ({qty} units) of {symbol} at ₹{float(price):.2f}. "
                "Cash was not credited. A short can lose more than the move on this chart. "
                "Practice only — not a live order. It shows under Portfolio → F&O."
            ),
            fillKind="paper_future",
            sessionPhase="paper",
        )
    if normalized_side == "BUY" and existing is not None and existing.quantity < 0:
        cover = min(qty, abs(existing.quantity))
        left = abs(existing.quantity) - cover
        _write_paper_future_qty(
            db,
            user_id=user_id,
            symbol=symbol,
            quantity=-left,
            avg_price=existing.avg_price,
            last_price=float(price),
            existing=existing,
        )
        if qty == cover:
            return OrderResponse(
                status="ok",
                order=order,
                message=(
                    f"Paper short closed, {lots} lot of {symbol} at ₹{float(price):.2f}. "
                    "Practice only — not a live order."
                ),
                fillKind="paper_future",
                sessionPhase="paper",
            )
        order = Order(
            symbol=symbol,
            qty=qty - cover,
            side=normalized_side,
            orderType="MARKET",
            tag="paper-future",
        )
    try:
        response, _ = _execute_order_at_price(
            db=db,
            order=order,
            execution_price=float(price),
            user_id=user_id,
            fill_kind="paper_future",
            session_phase="paper",
            # Futures post margin, not full notional. Without this the wallet was
            # debited the whole contract value (₹16.9L for one NIFTY lot) instead
            # of the ~₹3.7L the ticket preview shows.
            margin_pct=_futures_margin_pct(symbol, float(price), lot_size),
        )
    except ValueError as exc:
        return OrderResponse(
            status="error",
            order=order,
            message=str(exc),
            errorCode="INVALID_FUTURE",
        )
    if response.status == "ok":
        verb = "bought" if normalized_side == "BUY" else "sold"
        response.message = (
            f"Paper {verb} {lots} lot ({qty} units) of {symbol} "
            f"at ₹{float(price):.2f}. "
            f"Practice only — not a live order. It shows under Portfolio → F&O."
        )
    return response


def place_order(
    db: Session,
    order: Order,
    user_id: int = 1,
    idempotency_key: str | None = None,
    trace_id: str | None = None,
) -> OrderResponse:
    """Place a buy or sell order with idempotency and deterministic status handling."""
    normalized_order = _normalize_order_payload(order, idempotency_key=idempotency_key)
    resolved_trace_id = (trace_id or f"trc-{uuid4().hex[:16]}").strip()

    try:
        normalized_order.side = _normalize_side(normalized_order.side)
        normalized_order.orderType = _normalize_order_type(getattr(normalized_order, "orderType", "MARKET"))
        normalized_order.validity = _normalize_validity(getattr(normalized_order, "validity", "DAY"))
    except ValueError as exc:
        message = str(exc)
        error_code = "INVALID_SIDE"
        if "orderType" in message:
            error_code = "INVALID_ORDER_TYPE"
        elif "validity" in message:
            error_code = "INVALID_VALIDITY"
        return OrderResponse(
            status="error",
            order=normalized_order,
            message=message,
            traceId=resolved_trace_id,
            idempotencyKey=normalized_order.idempotencyKey,
            errorCode=error_code,
        )

    if not normalized_order.symbol:
        return OrderResponse(
            status="error",
            order=normalized_order,
            message="Symbol is required",
            traceId=resolved_trace_id,
            idempotencyKey=normalized_order.idempotencyKey,
            errorCode="INVALID_SYMBOL",
        )

    if normalized_order.qty <= 0:
        return OrderResponse(
            status="error",
            order=normalized_order,
            message="Quantity must be greater than zero",
            traceId=resolved_trace_id,
            idempotencyKey=normalized_order.idempotencyKey,
            errorCode="INVALID_QUANTITY",
        )

    if normalized_order.side not in {"BUY", "SELL"}:
        return OrderResponse(
            status="error",
            order=normalized_order,
            message="Side must be BUY or SELL",
            traceId=resolved_trace_id,
            idempotencyKey=normalized_order.idempotencyKey,
            errorCode="INVALID_SIDE",
        )

    if (
        normalized_order.idempotencyKey
        and len(normalized_order.idempotencyKey) > MAX_IDEMPOTENCY_KEY_LENGTH
    ):
        return OrderResponse(
            status="error",
            order=normalized_order,
            message=f"Idempotency key exceeds {MAX_IDEMPOTENCY_KEY_LENGTH} characters",
            traceId=resolved_trace_id,
            idempotencyKey=normalized_order.idempotencyKey,
            errorCode="INVALID_IDEMPOTENCY_KEY",
        )

    current_fingerprint: str | None = None
    if normalized_order.idempotencyKey:
        current_fingerprint = _build_request_fingerprint(normalized_order)
        duplicate_order = _latest_order_by_idempotency_key(
            db,
            user_id=user_id,
            idempotency_key=normalized_order.idempotencyKey,
        )
        if duplicate_order:
            same_payload = _is_same_idempotent_payload(
                duplicate_order,
                normalized_order,
                fingerprint=current_fingerprint,
            )
            if not same_payload:
                return _idempotency_reused_response(normalized_order, duplicate_order, resolved_trace_id)

            return _duplicate_order_response(normalized_order, duplicate_order, resolved_trace_id)
    # BYSEL is paper/simulation trading: allow practice fills outside NSE hours
    # using the latest available quote (last session). Live NSE gatekeeping is
    # informational only — do not hard-block paper orders after session close.
    market = is_market_open()
    after_hours_paper = not market.isOpen
    market_message = str(getattr(market, "message", "") or "")
    if market.isOpen:
        session_phase = "open"
    elif "weekend" in market_message.lower():
        session_phase = "weekend"
    elif "holiday" in market_message.lower():
        session_phase = "holiday"
    else:
        session_phase = "closed"

    live_quote: dict = {}
    fill_kind = "live"
    if after_hours_paper:
        # Prefer last known print — skip a live Yahoo hop when the tape is closed.
        known = last_known_print(normalized_order.symbol)
        if known and float(known.get("last") or 0.0) > 0:
            live_quote = known
            fill_kind = "last_session"
        else:
            holding = (
                db.query(HoldingModel)
                .filter(
                    HoldingModel.symbol == normalized_order.symbol,
                    HoldingModel.user_id == user_id,
                )
                .first()
            )
            book_last = float(getattr(holding, "last_price", 0.0) or 0.0) if holding else 0.0
            if book_last > 0:
                live_quote = {"symbol": normalized_order.symbol, "last": book_last}
                fill_kind = "last_session"
            else:
                live_quote = fetch_quote(normalized_order.symbol)
                fill_kind = "last_session"
    else:
        live_quote = fetch_quote(normalized_order.symbol)

    live_price = float(live_quote.get("last") or 0.0)

    if live_price <= 0:
        return OrderResponse(
            status="error",
            order=normalized_order,
            message=(
                f"No last session print for {normalized_order.symbol}"
                if after_hours_paper
                else f"Could not fetch live price for {normalized_order.symbol}"
            ),
            traceId=resolved_trace_id,
            idempotencyKey=normalized_order.idempotencyKey,
            errorCode="PRICE_UNAVAILABLE",
            fillKind=fill_kind if after_hours_paper else None,
            sessionPhase=session_phase,
        )

    if normalized_order.orderType in {"LIMIT", "SL", "SLM"} and not _should_trigger(normalized_order, live_price):
        if normalized_order.validity == "IOC":
            return OrderResponse(
                status="error",
                order=normalized_order,
                message="IOC order cancelled because trigger/limit condition was not met",
                traceId=resolved_trace_id,
                idempotencyKey=normalized_order.idempotencyKey,
                errorCode="TRIGGER_NOT_MET",
            )

        trigger = _create_trigger_entry(db, normalized_order, user_id=user_id)
        return OrderResponse(
            status="ok",
            order=normalized_order,
            message=f"Order accepted as server-side trigger (id={trigger.id}) and will execute when conditions are met",
            orderStatus="PENDING",
            traceId=resolved_trace_id,
            idempotencyKey=normalized_order.idempotencyKey,
        )

    exec_price = _execution_price(normalized_order, live_price)
    try:
        response, _ = _execute_order_at_price(
            db=db,
            order=normalized_order,
            execution_price=exec_price,
            user_id=user_id,
            idempotency_key=normalized_order.idempotencyKey,
            trace_id=resolved_trace_id,
            after_hours_paper=after_hours_paper,
            fill_kind=fill_kind,
            session_phase=session_phase,
        )
        return response
    except LifecycleTransitionError as exc:
        db.rollback()
        logger.warning(
            "order.lifecycle.invalid_transition trace_id=%s user_id=%s symbol=%s from=%s to=%s",
            resolved_trace_id,
            user_id,
            normalized_order.symbol,
            exc.current_status,
            exc.next_status,
        )
        return OrderResponse(
            status="error",
            order=normalized_order,
            message=str(exc),
            traceId=resolved_trace_id,
            idempotencyKey=normalized_order.idempotencyKey,
            errorCode=exc.error_code,
        )
    except IntegrityError:
        db.rollback()
        if normalized_order.idempotencyKey:
            duplicate_order = _latest_order_by_idempotency_key(
                db,
                user_id=user_id,
                idempotency_key=normalized_order.idempotencyKey,
            )
            if duplicate_order:
                same_payload = _is_same_idempotent_payload(
                    duplicate_order,
                    normalized_order,
                    fingerprint=current_fingerprint,
                )
                if not same_payload:
                    return _idempotency_reused_response(normalized_order, duplicate_order, resolved_trace_id)
                return _duplicate_order_response(normalized_order, duplicate_order, resolved_trace_id)

        logger.exception(
            "order.execution.integrity_error trace_id=%s user_id=%s symbol=%s",
            resolved_trace_id,
            user_id,
            normalized_order.symbol,
        )
        return OrderResponse(
            status="error",
            order=normalized_order,
            message="Could not process order at this time. Please retry.",
            traceId=resolved_trace_id,
            idempotencyKey=normalized_order.idempotencyKey,
            errorCode="ORDER_EXECUTION_FAILED",
        )
