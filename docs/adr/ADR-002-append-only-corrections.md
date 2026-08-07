# ADR-002: Append-only ledger; corrections are reversing entries

**Status:** Accepted · **Date:** 2026-08-07

## Context

A ledger that can be edited is not evidence; it is a spreadsheet. Real
processors correct mistakes by posting *new* reversing entries so the audit
trail records both the error and its correction (blueprint §10 Phase 0:
"corrections are new reversing entries, never mutations").

## Decision

`ledger_transaction` and `posting` rows can never be updated or deleted —
enforced **in the database** by `BEFORE UPDATE OR DELETE` triggers that raise,
so no buggy or bypassing code path can mutate history. Balanced-entry
enforcement also lives in the database, as a deferred constraint trigger
checked at commit.

Holds are deliberately *not* ledger records: an authorization hold is mutable
state (ACTIVE → CAPTURED/RELEASED/EXPIRED), so `hold` rows may change status
exactly once — identity fields are trigger-immutable and rows are never
deleted.

We use plain JDBC (`JdbcClient`), not JPA: an entity-mutation ORM is the
wrong tool for rows whose defining property is that they cannot mutate.

Test resets use `TRUNCATE`, which does not fire row-level triggers — the one
sanctioned way to clear a test database, unavailable to application code
paths that operate row-by-row.

## Consequences

- Replayability comes free: the posting log ordered by `seq` *is* the event
  stream, and invariant 5 (replay reproduces balances) is testable directly.
- Refunds, reversals, and chargebacks (Phases 1 and 4) are ordinary
  forward postings, not special cases.
- `DatabaseGuardrailsTest` attacks the schema with raw SQL to prove the
  triggers hold even against code that skips the service layer.
