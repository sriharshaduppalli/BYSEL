<!-- Title format: <area>: <what changed> (e.g. "backend: fix paper-futures margin debit") -->

## What changed
<!-- 2-4 bullets. What behaviour changed for a user or an operator? -->

## Why
<!-- Link the issue, or one line on the motivation. -->

## How it was tested
- [ ] Backend tests (`pytest tests` in `backend/`) — local run green
- [ ] Android unit tests (`gradlew :app:testDebugUnitTest`) or compile check — green
- [ ] ISM submodule tests, if `backend/vendor/indian_stock_market` changed
- [ ] Manually exercised the affected screen/endpoint on device or curl

## Honesty check (BYSEL-specific)
<!-- If this touches data shown to users: no invented prices/OI/probabilities,
     teaching data labelled as synthetic, predictions labelled as bias scores. -->
- [ ] No fabricated market data introduced; synthetic/teaching content stays labelled

## Rollout / risk
<!-- Anything that needs a config change, migration, or staged deploy? -->
