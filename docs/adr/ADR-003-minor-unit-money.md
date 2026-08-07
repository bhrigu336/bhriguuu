# ADR-003: Money as bigint minor units plus ISO 4217 currency code

**Status:** Accepted · **Date:** 2026-08-07

## Context

Money representation is the first place a payments codebase quietly rots.
Floating point is disqualified outright (0.1 + 0.2 ≠ 0.3). The real
contenders are arbitrary-precision decimals (`NUMERIC` / `BigDecimal`) and
integer minor units (paise, cents) with a currency code.

## Decision

`bigint` minor units everywhere, paired with a `char(3)` ISO 4217 code, and
`Math.addExact` on every application-side sum so overflow throws instead of
wrapping.

- ISO 8583 itself carries amounts as integer minor units (DE4), so Phase 1's
  codec maps 1:1 with no conversion layer.
- Integer arithmetic is exact, cheap, and has unambiguous equality — the
  right properties for invariant checks that must balance to zero.
- Exponent differences (JPY has 0 decimals, BHD has 3) are metadata about
  *display*, not arithmetic; they enter later with the currency table, not
  the ledger core.
- Postings additionally carry their currency and a trigger rejects postings
  whose currency differs from the account's, so cross-currency amounts can
  never silently sum. FX (Phase 2+) will be explicit paired postings, never
  implicit conversion.

## Consequences

- No rounding policy is needed in the ledger core at all; rounding becomes a
  concern only where derived amounts appear (interchange percentages,
  Phase 2), which will get its own ADR.
- `bigint` bounds are ~9.2 × 10¹⁸ minor units — beyond any plausible
  sandbox volume; overflow is still guarded, not assumed away.
