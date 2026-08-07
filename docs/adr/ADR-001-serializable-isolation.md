# ADR-001: Serializable isolation with retry, not optimistic locking

**Status:** Accepted · **Date:** 2026-08-07

## Context

Every ledger write is a multi-row unit of work: insert transaction header,
insert postings, adjust one materialized balance per touched account, and
enforce the availability guard (invariant 6). Under concurrency the classic
failure is two transactions both reading available=₹100, both spending ₹80,
and both committing — a lost update that overdraws the account.

Options considered:

1. **Serializable isolation + retry on SQLSTATE 40001** — PostgreSQL's SSI
   proves each interleaving equivalent to some serial order or aborts it.
2. **Optimistic version columns** — a `version` on `account_balance`,
   compare-and-swap updates, retry on conflict.
3. **Pessimistic `SELECT ... FOR UPDATE`** — lock balance rows up front.

## Decision

Serializable isolation (`SerializableTx`, jittered retry, bounded attempts)
for every ledger unit of work.

- It protects **whole predicates**, not just rows we remembered to version:
  the availability check reads `account_balance` *and* implicitly depends on
  postings and holds; SSI guards all of it without us enumerating the
  read set. Optimistic versioning only protects columns we thought to cover.
- The retry loop is the same code either way — 40001 and a CAS miss both mean
  "replay the unit of work" — so serializable buys strictly more safety for
  the same application complexity.
- The known cost is throughput under hot-row contention. That is acceptable
  in Phase 0 and *measurable*: the concurrency hammer test doubles as the
  benchmark harness, and the blueprint (§10 Phase 0) calls for publishing
  serializable-vs-optimistic numbers. If a future phase needs the escape
  hatch, it will be its own ADR with data attached.

## Consequences

- Every service entry point must be idempotent and safely replayable,
  which Phase 0 requires anyway (invariant 4) — the two designs reinforce
  each other.
- Callers can still see `ConcurrencyFailureException` after retry
  exhaustion; API clients are expected to retry with the same idempotency
  key, which is exactly the semantics a payment switch needs.
- `ConcurrencyHammerTest` (100 virtual threads, one hot account) pins the
  behavior: exactly the affordable number of spends succeed, none are lost.
