"""Cross-layer TA math parity and ISM query-contract reliability tests."""
from __future__ import annotations

from app.stock_enricher import _calc_atr, _calc_rsi
from indian_stock_llm.analysis_math import (
    company_performance_scorecard,
    graham_intrinsic_value,
    structural_targets,
    trend_stage_analysis,
    wilder_rsi,
)
from indian_stock_llm.answer_composer import compose_structured_answer
from indian_stock_llm.calculations import _atr_last, _rsi_last
from indian_stock_llm.prediction import PredictionEngine
from indian_stock_llm.query_contract import resolve_query_contract
from indian_stock_llm.symbol_linker import link_symbols


def test_wilder_rsi_parity_across_all_backend_and_ism_layers():
    # 30 bars of realistic NSE price closes with mixed up and down swings
    closes = [
        2800.0, 2815.5, 2808.0, 2822.0, 2835.0, 2829.5, 2841.0, 2855.0, 2848.0, 2862.5,
        2870.0, 2858.0, 2845.0, 2852.0, 2868.0, 2880.0, 2872.0, 2890.0, 2905.0, 2898.0,
        2912.0, 2925.0, 2910.0, 2895.0, 2908.0, 2922.0, 2935.0, 2928.0, 2945.0, 2960.0,
    ]
    r_enricher = _calc_rsi(closes, 14)
    r_math = round(wilder_rsi(closes, 14), 2)
    r_calc = round(_rsi_last(closes, 14), 2)

    assert r_enricher is not None
    assert r_math is not None
    assert r_enricher == r_math == r_calc


def test_wilder_atr_parity_between_enricher_and_calculations():
    closes = [100.0 + (i * 1.2 if i % 3 != 0 else -0.8) for i in range(25)]
    highs = [c + 2.5 for c in closes]
    lows = [c - 2.0 for c in closes]

    atr_enricher = _calc_atr(highs, lows, closes, 14)
    atr_calc = round(_atr_last(highs, lows, closes, 14), 2)

    assert atr_enricher is not None
    assert atr_enricher == atr_calc


def test_no_synthetic_percentage_bands_when_atr_and_structure_missing():
    targets = structural_targets(
        price=1500.0,
        stop=None,
        atr_val=None,
        pivots=None,
        fib=None,
        resistance=None,
        bb_upper=None,
    )
    assert targets["target_1"] is None
    assert targets["target_2"] is None

    bands = PredictionEngine._bands(
        price=1500.0,
        atr_val=None,
        support=None,
        resistance=None,
        event_blackout=None,
    )
    assert bands == {}


def test_expanded_indian_market_definitions_route_to_literacy():
    queries = [
        "What is ROCE?",
        "What is India VIX?",
        "What is book value?",
        "What is market cap?",
        "Explain PCR in options",
        "What is ASM and GSM in NSE?",
        "What is Supertrend indicator?",
        "What is XIRR?",
    ]
    for q in queries:
        contract = resolve_query_contract(q)
        assert contract.profile == "literacy", (q, contract.profile, contract.slots.symbol)
        assert not contract.needs_symbol, (q, contract.needs_symbol)


def test_graham_intrinsic_value_and_company_performance_scorecard():
    # EPS=40, Book Value=200 -> Graham = sqrt(22.5 * 40 * 200) = sqrt(180000) = 424.26
    g = graham_intrinsic_value(eps=40.0, book_value=200.0, price=350.0)
    assert g["graham_number"] == 424.26
    assert g["margin_of_safety_pct"] is not None and g["margin_of_safety_pct"] > 15.0

    perf = company_performance_scorecard(
        {
            "eps": 40.0,
            "roe": 22.5,
            "operating_margin_pct": 18.0,
            "profit_margin_pct": 14.0,
            "revenue_growth": 15.0,
            "earnings_growth": 18.0,
            "debt_to_equity": 0.25,
            "current_ratio": 1.8,
            "free_cash_flow": 50_000_000_000.0,
            "market_cap": 1_000_000_000_000.0,
            "book_value": 200.0,
        },
        price=350.0,
        pe=18.0,
    )
    assert perf["grade"] == "strong"
    assert perf["quality_score"] == 9
    assert perf["fcf_yield_pct"] == 5.0
    assert perf["graham_number"] == 424.26


def test_trend_stage_and_cpr_breakout_analysis():
    # 210 bars steadily rising -> Price > SMA50 > SMA200 (Stage 2 Advancing)
    closes = [100.0 + i * 0.5 for i in range(210)]
    cpr = {"P": 200.0, "TC": 200.2, "BC": 199.8, "width_pct": 0.18}
    stage = trend_stage_analysis(closes, cpr=cpr)
    assert stage["dma_regime"] == "golden_cross_bullish"
    assert stage["weinstein_stage"] == "stage_2_advancing"
    assert stage["cpr_position"] == "above_tc_bullish"
    assert stage["narrow_cpr_breakout_alert"] is True


def test_ambiguous_english_word_tickers_require_stock_context():
    # "crude oil" must not link OIL (Oil India), but Asian Paints must link ASIANPAINT
    assert link_symbols("How does crude oil affect Asian Paints?") == ["ASIANPAINT"]
    # Lowercase "clean" in a technical sentence must not link CLEAN (Clean Science)
    assert link_symbols("Is this a clean breakout on the chart?") == []
    # ALL-CAPS ticker or explicit "share" context must link
    assert "IDEA" in link_symbols("Analyze IDEA")
    assert "IDEA" in link_symbols("What is idea share price?")


def test_indian_macro_transmission_cards_render_deterministically():
    crude_q = "How does crude oil price rise impact Indian market sectors?"
    contract = resolve_query_contract(crude_q)
    assert contract.profile == "literacy"
    ans = compose_structured_answer(
        query=crude_q,
        intent="market_literacy",
        market_context={},
        context_lines=[],
        profile="literacy",
    )
    assert ans is not None
    assert "Brent Crude Oil" in ans
    assert "ASIANPAINT" in ans
    assert "ONGC" in ans


def test_order_snapshot_and_paper_order_xray_engine():
    from app.order_snapshot_xray import (
        build_orders_xray_answer,
        is_order_xray_request,
        parse_orders_from_text,
    )

    assert is_order_xray_request("Review my paper orders and suggest improvements") is True
    assert is_order_xray_request("BUY 50 RELIANCE @ 1480") is True

    parsed = parse_orders_from_text("BUY 50 RELIANCE @ 1480 and SELL 20 TCS at 3400")
    assert len(parsed) == 2
    assert parsed[0]["symbol"] == "RELIANCE"
    assert parsed[0]["side"] == "BUY"
    assert parsed[0]["qty"] == 50
    assert parsed[0]["order_price"] == 1480.0
    assert parsed[1]["symbol"] == "TCS"
    assert parsed[1]["side"] == "SELL"

    res = build_orders_xray_answer(
        query="Review my paper orders",
        order_rows=[
            {
                "symbol": "RELIANCE",
                "side": "BUY",
                "qty": 25,
                "order_price": 1450.0,
                "order_type": "LIMIT",
                "status": "PENDING",
            }
        ],
    )
    assert res["source"] == "indian-stock-llm"
    assert "RELIANCE · BUY 25 qty" in res["answer"]
    assert "Setup Verdict:" in res["answer"]
    assert "Best Action / Suggestion:" in res["answer"]

    # Multi-line Zerodha Kite OCR layout
    kite_ocr = (
        "Orders   Open (1)   Executed (1)\n"
        "BUY   50 / 50   10:18:42   COMPLETE\n"
        "RELIANCE   1385.00\n"
        "NSE   CNC   LIMIT   LTP 1377.50\n"
        "BUY   30 / 30   11:04:15   OPEN\n"
        "HDFCBANK   835.00\n"
        "NSE   CNC   LIMIT   LTP 846.00\n"
    )
    kite_rows = parse_orders_from_text(kite_ocr)
    assert len(kite_rows) == 2
    assert (kite_rows[0]["symbol"], kite_rows[0]["side"], kite_rows[0]["qty"], kite_rows[0]["order_price"]) == (
        "RELIANCE",
        "BUY",
        50,
        1385.0,
    )
    assert (kite_rows[1]["symbol"], kite_rows[1]["side"], kite_rows[1]["qty"], kite_rows[1]["order_price"]) == (
        "HDFCBANK",
        "BUY",
        30,
        835.0,
    )

    # Multi-line Groww company-name card OCR layout
    groww_ocr = (
        "Orders\n"
        "Infosys\n"
        "BUY   Delivery   Limit\n"
        "Qty: 25   Order price: 1080.00   Status: Open\n"
        "State Bank of India\n"
        "SELL  Intraday   Limit\n"
        "Qty: 100   Order price: 1175.00   Status: Executed\n"
    )
    groww_rows = parse_orders_from_text(groww_ocr)
    assert len(groww_rows) == 2
    assert (groww_rows[0]["symbol"], groww_rows[0]["side"], groww_rows[0]["qty"], groww_rows[0]["order_price"]) == (
        "INFY",
        "BUY",
        25,
        1080.0,
    )
    assert (groww_rows[1]["symbol"], groww_rows[1]["side"], groww_rows[1]["qty"], groww_rows[1]["order_price"]) == (
        "SBIN",
        "SELL",
        100,
        1175.0,
    )


def test_zerodha_market_depth_screenshot_is_analyzed():
    """A Zerodha market-depth capture must yield the ladder, spread and imbalance."""
    from app.order_snapshot_xray import build_orders_xray_answer, parse_market_depth_from_text

    ocr = (
        "ITC\nBID\n263.15\n263.10\n263.05\n263.00\n262.95\nTotal\nOpen\nLow\nVolume\nLTQ\n"
        "ORDERS\n1\n10\n20\n21\n7\nQTY.\n450\n2846\n10099\n5403\n3809\n260.50\n260.00\n7\n"
        "OFFER\n263.20\n263.30\n263.35\n263.40\n263.45\nTotal\nHigh\nClose\nAvg. price\n"
        "ORDERS\n1\n3\n16\n20\n17\nQTY.\n108\n934\n3860\n5249\n8543\n263.50\n260.75\n262.48"
    )
    depth = parse_market_depth_from_text(ocr)
    assert depth is not None
    assert depth["symbol"] == "ITC"
    # Ladder prices stay in screenshot order, top of book first.
    assert [b["price"] for b in depth["bids"]] == [263.15, 263.10, 263.05, 263.00, 262.95]
    assert [o["price"] for o in depth["offers"]] == [263.20, 263.30, 263.35, 263.40, 263.45]
    # Each level keeps its own order count and quantity — no column bleed.
    assert depth["bids"][2] == {"price": 263.05, "orders": 20, "qty": 10099}
    assert depth["offers"][4] == {"price": 263.45, "orders": 17, "qty": 8543}
    # Session stats are paired with their own labels, not shifted by a clipped one.
    assert depth["stats"]["open"] == 260.5
    assert depth["stats"]["high"] == 263.5
    assert depth["stats"]["low"] == 260.0
    assert depth["stats"]["prev_close"] == 260.75
    assert depth["stats"]["vwap"] == 262.48
    assert depth["stats"]["ltq"] == 7.0
    assert "volume" not in depth["stats"]  # clipped in this capture — never invented

    # Exercise the rendered card directly (a real image is not needed here).
    from app.order_snapshot_xray import build_market_depth_answer

    rendered = build_market_depth_answer(depth)
    assert rendered["symbol"] == "ITC"
    assert rendered["snapshot_type"] == "market_depth"
    assert "Market Depth X-Ray · ITC" in rendered["answer"]
    assert "₹263.15" in rendered["answer"] and "₹263.20" in rendered["answer"]
    assert "Spread ₹0.05" in rendered["answer"]
    assert "10,099" in rendered["answer"]  # heaviest bid quantity
    assert "8,543" in rendered["answer"]  # heaviest offer quantity
    assert "not a SEBI RA" in rendered["answer"]


def test_zerodha_holdings_screenshot_pnl_matches_broker():
    """Holdings rows must keep qty/avg/LTP aligned so P&L reproduces the broker's."""
    from app.order_snapshot_xray import parse_holdings_from_text

    ocr = (
        "8â€¢.47\nNIFTY 50\nNIFTY BANK\n24870.10-213.651-0.85%) 55,149.40 -606.05 (-1.08%)\n"
        "Holdings O\nInvested\n700 â€¢ 103.65\n734GS2064-GS\nInvested 72,557.00\n"
        "Oty.60 â€¢ Avg. 1.807.70\nACC\ninvested\nQty.3S â€¢ Avg. 2,311.77\nASIANPAINT\n"
        "Invested 80.912.00\nQty 800\nâ€¢ Avg. 383.64\nCOALINDIA\nInvested 3,06.912.50 EVENI\n"
        "Qty.800 â€¢ Avg, 411.01\nDay's\nPositions\nCurrent\n-505.49 -0.04%\nFamily O AnalytiCS\n"
        "â€¢0.20%\n-142.00\nLTP 103.45\nâ€¢0.74%\nâ€¢804.00\nLIP 1,821.10 (-1.56%)\n+6,735.00\n"
        "LTP 2,504.20 (-2.44%)\n-2.42*\n-7.432.so\n374.35 (-1.02%)\n-17,487.53\n-3.09%\n-1.23"
    )
    rows = parse_holdings_from_text(ocr)
    by_symbol = {r["symbol"]: r for r in rows if r.get("symbol")}
    assert set(by_symbol) == {"ACC", "ASIANPAINT", "COALINDIA"}

    # The bond row is preserved as an unscored position rather than silently dropped.
    unscored = [r for r in rows if r.get("unscored")]
    assert any("734GS2064-GS" in str(r.get("label")) for r in unscored)
    bond = next(r for r in unscored if "734GS2064-GS" in str(r.get("label")))
    assert bond["qty"] == 700 and bond["avg_price"] == 103.65 and bond["ltp"] == 103.45

    # Indian lakh grouping ("1.807.70" = 1807.70) must parse, and the OCR'd
    # "Qty.3S" must recover as 35.
    assert by_symbol["ACC"]["qty"] == 60 and by_symbol["ACC"]["avg_price"] == 1807.70
    assert by_symbol["ASIANPAINT"]["qty"] == 35 and by_symbol["ASIANPAINT"]["avg_price"] == 2311.77
    assert by_symbol["COALINDIA"]["qty"] == 800 and by_symbol["COALINDIA"]["avg_price"] == 383.64

    # LTP column pairs with the rows, so P&L equals the broker's own figures.
    assert by_symbol["ACC"]["ltp"] == 1821.10
    assert by_symbol["ASIANPAINT"]["ltp"] == 2504.20
    assert by_symbol["COALINDIA"]["ltp"] == 374.35
    acc_pnl = round(by_symbol["ACC"]["qty"] * by_symbol["ACC"]["ltp"] - 60 * 1807.70, 2)
    assert acc_pnl == 804.00
    coal_pnl = round(800 * 374.35 - 800 * 383.64, 2)
    assert coal_pnl == -7432.00

    # Rendered output must show the bond as held-but-unscored, never invent a score.
    from app.order_snapshot_xray import build_holdings_answer

    rendered = build_holdings_answer(rows)
    assert "Held, but not scored:" in rendered["answer"]
    assert "734GS2064-GS" in rendered["answer"]
    assert rendered["snapshot_type"] == "holdings"


def test_shareholding_pack_never_invents_pledge():
    """Promoter holding is a documented proxy and pledge must never be fabricated."""
    from indian_stock_llm.analysis_math import shareholding_from_fund

    # A strong Indian register: high promoter + meaningful institutions.
    strong = shareholding_from_fund(
        {"held_percent_insiders": 51.86, "held_percent_institutions": 28.55},
        symbol="RELIANCE",
    )
    assert strong["ok"] is True
    assert strong["promoter_pct"] == 51.86
    assert strong["institutional_pct"] == 28.55
    assert strong["grade"] == "strong_alignment"
    assert strong["promoter_proxy"] is True
    # Pledge is unavailable upstream — reported as None with a reason, never guessed.
    assert strong["pledge_pct"] is None
    assert "not available" in strong["pledge_reason"].lower()
    assert any("promoter holding" in f.lower() for f in strong["flags"])

    # Weak alignment: low promoter + low institutions.
    weak = shareholding_from_fund(
        {"held_percent_insiders": 12.0, "held_percent_institutions": 3.0},
        symbol="XYZ",
    )
    assert weak["grade"] == "weak_alignment"
    assert any("low institutional" in f.lower() for f in weak["flags"])

    # Missing data must degrade quietly, not crash or invent numbers.
    empty = shareholding_from_fund({}, symbol="ABC")
    assert empty["ok"] is False
    assert empty["promoter_pct"] is None
    assert empty["grade"] is None
    assert empty["pledge_pct"] is None


def test_confidence_reflects_data_not_retrieval_volume(monkeypatch):
    """An answer with no price data must not report high confidence.

    Confidence used to be 0.65 + 0.1 * len(context_items), i.e. a function of how
    many KB snippets matched. With OHLCV unavailable the assistant still answered
    "Matched instrument: RELIANCE" at 0.95 confidence.
    """
    from indian_stock_llm import analysis_math as am
    from indian_stock_llm import StockMarketAssistant

    a = StockMarketAssistant()

    # Healthy path: real bars -> high confidence.
    ok = a.ask("Technical analysis of RELIANCE")
    assert ok.confidence >= 0.7, ok.confidence

    # Data outage: no bars at all -> confidence must collapse.
    monkeypatch.setattr(am, "_load_ohlcv", lambda *args, **kwargs: None)
    dead = a.ask("Technical analysis of RELIANCE")
    assert dead.confidence <= 0.45, dead.confidence
    assert "unavailable" in dead.answer.lower()
    assert (dead.diagnostics or {}).get("error_reason") == "no_live_price_data"


def test_unknown_symbol_is_not_scored_confident(monkeypatch):
    """A 'name a ticker' reply is not an answer and must not score high."""
    from indian_stock_llm import StockMarketAssistant

    a = StockMarketAssistant()
    r = a.ask("Technical analysis of ZZZZNOTREAL")
    assert r.confidence <= 0.35, r.confidence


def test_caches_are_bounded_and_coalesce(monkeypatch):
    """The module-level caches must not grow without limit, and concurrent
    misses for the same key must issue a single upstream fetch."""
    import threading
    import time as _t

    from indian_stock_llm import analysis_math as am

    # Bounded growth.
    for i in range(400):
        am._cache_put_bounded(am._FUNDAMENTALS_CACHE, "T%d" % i, (_t.time(), {}))
    assert len(am._FUNDAMENTALS_CACHE) <= am._CACHE_MAX_ENTRIES

    # Coalescing: N threads, same key, exactly one upstream call.
    calls = {"n": 0}
    orig = am._fundamentals_from_yfinance_uncached

    def counted(sym):
        calls["n"] += 1
        _t.sleep(0.1)
        return orig(sym)

    monkeypatch.setattr(am, "_fundamentals_from_yfinance_uncached", counted)
    am._FUNDAMENTALS_CACHE.clear()
    am._FUNDAMENTALS_LOCKS.clear()
    threads = [
        threading.Thread(target=lambda: am._fundamentals_from_yfinance("TCS"))
        for _ in range(5)
    ]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    assert calls["n"] == 1, "expected 1 coalesced fetch, got %d" % calls["n"]


def test_trade_plan_levels_never_contradict_their_action():
    """Whatever action the engine picks, its levels must agree with that action.

    The engine previously reused the BUY-side target branches for reductions, so a
    TRIM emitted a stop *below* price plus a target *above* it, and then claimed
    "close above <stop below price> invalidates" — a plan that contradicts itself.

    This asserts the invariant rather than a specific action. Bearish and bullish
    packs are built explicitly, because RSI deliberately no longer drives direction
    (see test_rsi_contributes_no_directional_score).
    """
    from indian_stock_llm.signal_engine import build_trade_plan

    def _pack(*, bullish: bool, price: float = 100.0) -> dict:
        return {
            "ok": True,
            "price": price,
            "wilder_rsi_14": 50.0,
            "atr_14": 3.0,
            "bollinger": {"pct_b": 0.9 if bullish else 0.05, "upper": price * 1.04},
            "pivots_classic": {"S1": price * 0.98, "R1": price * 1.05},
            "fibonacci": {"retracement_618": price * 0.97, "retracement_382": price * 0.99},
            "atr_stop": {
                "stop": price * 0.965,
                "target_1r": price * 1.03,
                "risk_rupees": 5000,
                "qty_for_risk": 100,
            },
            "supertrend": {"direction": "bullish" if bullish else "bearish", "line": price},
            "macd": {"histogram": 5.0 if bullish else -5.0},
            "stochastic": {"k": 90.0 if bullish else 10.0},
            "adx_approx": 30.0,
            "vs_nifty": {"rs_20d": 1.10 if bullish else 0.90},
            "volume": {"zscore_20": 1.5 if bullish else -1.5},
            "valuation_math": {"pe": 18.0 if bullish else 60.0, "peg": 1.0 if bullish else 3.0},
            "data_quality": {"degraded": False},
            "fo": {},
            "india_costs": {},
        }

    seen_actions: set[str] = set()
    for bullish in (True, False):
        plan = build_trade_plan(_pack(bullish=bullish), horizon="swing")
        action = plan["action"]
        seen_actions.add(action)
        price, stop, t1 = plan["price"], plan["stop"], plan["target_1"]
        assert stop is not None and t1 is not None, "levels missing for %s" % action
        if action in {"SELL", "TRIM"}:
            assert stop > price, "stop %s must sit above price %s on %s" % (stop, price, action)
            assert t1 < price, "T1 %s must sit below price %s on %s" % (t1, price, action)
            if plan.get("target_2"):
                assert plan["target_2"] < t1
            assert "above" in plan["invalidation"].lower()
        else:
            assert stop < price, "stop %s must sit below price %s on %s" % (stop, price, action)
            assert t1 > price, "T1 %s must sit above price %s on %s" % (t1, price, action)
            if plan.get("target_2"):
                assert plan["target_2"] > t1
            assert "below" in plan["invalidation"].lower()
        if plan.get("risk_reward") is not None:
            assert plan["risk_reward"] > 0

    # Bearish inputs must actually produce a reduction, or the sell-side branch
    # above is never exercised.
    assert "SELL" in seen_actions or "TRIM" in seen_actions, seen_actions


def test_rsi_contributes_no_directional_score():
    """RSI must not move the directional score either way.

    An earlier version scored RSI bands from a 2y sample that showed a clean
    monotonic relationship. Re-running on 10y and full history showed the effect
    was period-specific (IC went -0.147 on 2y to +0.006 on full history), so
    encoding it in either direction would be fitting noise. RSI is now
    descriptive context only.
    """
    from indian_stock_llm.signal_engine import build_trade_plan

    def _plan_at(rsi: float) -> dict:
        pack = {
            "ok": True,
            "price": 100.0,
            "wilder_rsi_14": rsi,
            "atr_14": 3.0,
            "bollinger": {},
            "pivots_classic": {},
            "fibonacci": {},
            "atr_stop": {"risk_rupees": 5000, "qty_for_risk": 100},
            "data_quality": {"degraded": False},
            "fo": {},
            "india_costs": {},
        }
        return build_trade_plan(pack, horizon="swing")

    scores = {rsi: _plan_at(rsi)["score"] for rsi in (18, 30, 45, 60, 72, 85)}
    # Every RSI band yields the same directional score.
    assert len(set(scores.values())) == 1, scores
    # But RSI must still be surfaced as context.
    out = _plan_at(82)
    text = " ".join(list(out.get("reasons_for") or []) + list(out.get("reasons_against") or []))
    assert "RSI" in text, text


def test_prediction_score_is_not_labelled_a_probability():
    """The horizon score is an indicator count, so the copy must not claim a probability."""
    from indian_stock_llm.prediction import PredictionEngine

    engine = PredictionEngine()
    signals = engine.predict({"price": 100.0, "wilder_rsi_14": 55.0, "atr_14": 2.0})
    if signals is None:
        return
    rationale = signals.swing.rationale.lower()
    assert "not a calibrated probability" in rationale
    assert "not a backtested win rate" in rationale


def test_order_xray_gate_does_not_hijack_portfolio_or_education():
    """Order X-Ray must claim order/holdings asks only, not portfolio or concept asks."""
    from indian_stock_llm.order_xray import is_order_xray_request

    # Should route to the order/holdings reader.
    for q in ("Review my orders", "Check my holdings", "BUY 50 RELIANCE @ 1480"):
        assert is_order_xray_request(q) is True, q

    # Must NOT be swallowed by order_xray: portfolio review and market concepts.
    for q in (
        "Analyze my portfolio",
        "How is my portfolio doing?",
        "What is market depth?",
        "How do I read market depth?",
        "What is diversification?",
    ):
        assert is_order_xray_request(q) is False, q


def test_stale_price_series_withholds_structure(monkeypatch):
    """A price series that is not current must not produce RSI/Supertrend levels."""
    from indian_stock_llm import order_xray

    def _stale_pack(symbol: str, **_kwargs):
        return {
            "ok": True,
            "symbol": symbol,
            "price": 1500.0,
            "price_as_of": "2026-01-05",
            "price_series_stale_days": 300,
            "wilder_rsi_14": 61.0,
            "atr_14": 20.0,
            "supertrend": {"direction": "bullish"},
            "trend_stage": {"weinstein_stage": "stage_2_advancing"},
            "company_performance": {"grade": "strong", "quality_score": 7, "quality_checks": 9},
            "pivots_classic": {"S1": 1480.0, "R1": 1520.0},
        }

    monkeypatch.setattr(order_xray, "build_p0_analysis_pack", _stale_pack)

    rows = [
        {
            "symbol": "RELIANCE",
            "label": "RELIANCE",
            "qty": 10,
            "avg_price": 1400.0,
            "ltp": 1500.0,
            "status": "HOLDING",
            "unscored": False,
        }
    ]
    rendered = order_xray.build_holdings_answer(rows)
    answer = rendered["answer"]
    assert rendered["snapshot_type"] == "holdings"
    # P&L survives, because it is computed from the capture, not the series.
    assert "Position P&L" in answer
    # The stale series is named, and no undated level is quoted.
    assert "Price data withheld" in answer
    assert "ATR stop" not in answer
    assert "S1 ₹" not in answer




