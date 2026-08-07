# Switchyard

*An open-source merchant acquiring stack — ISO 8583 authorization switch,
double-entry ledger, clearing & settlement, disputes, reconciliation — packaged
as a sandbox anyone can run on a laptop.*

> Docker Compose up, and you have a card network.

No real cards, no real money, no licences — by design. Switchyard simulates
**both sides** of the wire (the acquirer's switch *and* the card network and
issuers behind it), so you can make an issuer time out on demand, replay two
days of settlement in seconds, and reproduce the failures no production
sandbox will ever let you trigger. Think **LocalStack, but for card payments**.

## Status

**Phase 0 — The Ledger: built and green.** A correct, concurrent, append-only
double-entry ledger with authorization holds, idempotency, and six
invariants proven by 20 tests against a real PostgreSQL.

Two Phase 0 close-out items remain before tagging `v0.1.0-ledger`: the
published serializable-vs-optimistic benchmark and a committed OpenAPI spec
(W0.12 and W0.9 in the [execution plan](docs/plan/execution-plan.md)).

| Phase | Scope | Status |
|---|---|---|
| 0 | Double-entry ledger, holds, invariants | ✅ built, green |
| 1 | ISO 8583 codec + authorization switch | next |
| 2 | Capture, clearing, settlement, interchange | planned |
| 3 | Reconciliation & breaks | planned |
| 4–9 | Disputes, risk, tokenization, modern rails, chaos, dev surface | planned |

Full context: [project blueprint](docs/switchyard-blueprint.md) ·
[master execution plan](docs/plan/execution-plan.md) ·
[architecture decision records](docs/adr/)

## The six ledger invariants

Enforced in the database (triggers, deferred constraints) and in the service
layer, then proven by property tests on every commit:

1. Every transaction's debits equal its credits.
2. Summed across all accounts, the system nets to zero.
3. No posting is ever updated or deleted — corrections are reversing entries.
4. Replaying the same idempotency key N times produces exactly one set of postings.
5. Replaying the posting log from genesis reproduces the materialized balances.
6. Available balance = posted − active holds, and never goes negative unless
   the account explicitly allows it.

The suite includes a 100-virtual-thread concurrency hammer against a single
hot account (exactly the affordable number of spends succeed, none are lost —
verified over 20 consecutive runs), a replay-from-genesis test that folds an
11k-posting log and reproduces every balance exactly, and raw-SQL attacks
proving the append-only triggers hold even against code that bypasses the
service layer.

## Run it

```bash
docker compose up --build
# then
curl -s localhost:8080/admin/invariants   # {"healthy":true,...}
```

Or locally against your own PostgreSQL 16:

```bash
createdb ledger && createdb ledger_test   # role: switchyard/switchyard
./gradlew :services:ledger:bootRun        # service on :8080
./gradlew build                           # full invariant suite
```

### API sketch

```bash
# accounts
curl -X POST localhost:8080/accounts -H 'Content-Type: application/json' \
  -d '{"code":"cash","name":"Cash","type":"ASSET","currency":"INR","allowNegativeAvailable":true}'

# a balanced transaction (idempotent by key)
curl -X POST localhost:8080/transactions -H 'Content-Type: application/json' \
  -d '{"idempotencyKey":"pay-1","entries":[
        {"accountCode":"cash","direction":"DEBIT","amountMinor":50000},
        {"accountCode":"merchant","direction":"CREDIT","amountMinor":50000}]}'

# holds: reserve → release / capture / expire
curl -X POST localhost:8080/holds -H 'Content-Type: application/json' \
  -d '{"idempotencyKey":"auth-1","accountCode":"cardholder","amountMinor":50000}'

curl localhost:8080/accounts/cardholder/balance   # posted vs held vs available
```

## Stack

Java 21 (virtual threads) · Spring Boot · PostgreSQL 16 (serializable
isolation) · Flyway · jqwik property tests · Gradle · GitHub Actions.
Rationale for each choice lives in [docs/adr/](docs/adr/) and the
[blueprint §11](docs/switchyard-blueprint.md).

## Repository layout

```
services/ledger/    Phase 0 — the double-entry ledger service
docs/
  switchyard-blueprint.md   why this project, and why this shape
  plan/execution-plan.md    phases 0–9, workstreams, acceptance criteria
  adr/                      architecture decision records
docker-compose.yml  the sandbox entry point
```
