"""Bridge module re-exporting ISM's native Order Snapshot & Order-Book X-Ray Engine.

All OCR preprocessing, multi-broker order parsing, symbol linking, and P0 quant
evaluation run 100% inside `indian_stock_llm.order_xray` with zero external LLM calls.

Also covers non-order broker screenshots (Zerodha-style Market Depth and Holdings).
"""
from __future__ import annotations

from .ism_bootstrap import ensure_ism_on_path

ensure_ism_on_path()

from indian_stock_llm.order_xray import (  # noqa: E402,F401
    analyze_non_order_snapshot,
    build_holdings_answer,
    build_market_depth_answer,
    build_orders_xray_answer,
    extract_orders_from_image_base64,
    extract_text_from_image_bytes,
    is_order_xray_request,
    normalize_order_rows,
    parse_holdings_from_text,
    parse_market_depth_from_text,
    parse_orders_from_text,
)
