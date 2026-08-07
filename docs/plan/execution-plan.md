# Switchyard — Master Execution Plan

*Prepared August 2026 against the canonical blueprint at `docs/switchyard-blueprint.md`.
This document is the working plan of record: every phase, workstream, gate, and risk needed to
take Switchyard from the in-flight Phase 0 ledger to the v1.0.0 sandbox release.*

Status of this document: **living**. Update it at the close of every phase; record deviations as
ADRs, not silent edits.

---

## 1. Executive summary

**What Switchyard is.** An open-source merchant-acquiring stack: an ISO 8583 authorization switch,
a double-entry ledger, capture/clearing/settlement with interchange, disputes and chargebacks,
three-way reconciliation, a risk engine, a tokenization vault, and a forward-looking agentic-commerce
rail (AP2-style mandates, x402, ISO 20022 bridge) — packaged so that `docker compose up` gives any
developer a runnable, breakable card network on a laptop (Blueprint §1–§3).

**The two goals, in priority order.**

1. **A referral-grade portfolio for a Global Payments conversation.** The project is a deliberate
   scale model of an acquirer's actual business — same nouns, same protocol, same failure modes
   (Blueprint §1, §13).
2. **A public good: "LocalStack for card payments."** A deterministic fake-payments environment for
   CI, chaos testing, and learning — a category with a proven precedent and no free incumbent
   (Blueprint §3, §8). Adoption is a bonus, not the goal.

**Current state.** Phase 0 (the double-entry ledger) is being implemented right now on branch
`claude/chat-session-f8rip1`, as a Gradle Kotlin-DSL multi-module monorepo rooted at this repo, with
the first service at `services/ledger`. Decided stack for Phase 0 (binding; do not relitigate
without an ADR):

| Decision | Value |
|---|---|
| Language / runtime | Java 21 |
| Framework | Spring Boot 3.5 |
| Build | Gradle, Kotlin DSL, multi-module monorepo |
| Database | PostgreSQL 16, migrations via Flyway |
| Isolation strategy | `SERIALIZABLE` with retry-on-`40001` (serialization failure) |
| Immutability | Append-only enforced by DB triggers (block `UPDATE`/`DELETE` on postings) |
| Balance enforcement | Deferred constraint trigger: transactions must balance at commit |
| Holds | Tracked separately from posted balance; available = posted − active holds |
| Money representation | `long` minor units + ISO 4217 currency code |
| API | Thin REST |
| Testing | JUnit 5 + jqwik property tests |
| CI | GitHub Actions with a Postgres **service container** (not Testcontainers-dependent) |
| Distribution | Docker Compose is the end-user story |
| ADRs | `docs/adr/` — 000 record-decisions, 001 serializable isolation, 002 append-only corrections, 003 minor-unit money |

**The honest minimum viable impressive** is the end of Phase 3 (~3 months part-time): ledger +
switch + settlement + reconciliation (Blueprint §10, §14). Everything after that is compounding
upside, and every phase boundary is a legitimate stopping point.

---

## 2. Review of the blueprint's root thinking

As the senior reviewer of record, here is what was verified as sound and what deserves flags.

### 2.1 The decision matrix, restated and endorsed

Blueprint §5 scored seven candidates across seven axes. Candidate A (acquiring switch + ledger +
settlement, 30/35) won over B fraud engine (27), C agentic rail (26), D reconciliation engine (27),
E 8583⇄20022 gateway (29), F orchestration (24), G offline payments (27).

The decisive insight is not the point totals — those are subjective within ±2 — but the structural
observation that **D, E, and C are natural modules of A, not competitors**: reconciliation is
Phase 3, the 20022 gateway and agentic rail are Phase 7, and a risk engine (B) is Phase 5. One
codebase captures the top four candidates under a single narrative. That conclusion is robust even
if you dispute individual scores, which is the mark of a good decision: the ranking argument
doesn't depend on scoring precision. Endorsed without changes.

Also verified as sound:

- **The simulation stance** (Blueprint §2): writing both sides — switch and simulated
  network/issuers — using reserved test PANs requires no licences, no PCI audit, no real money, and
  is what makes deterministic fault injection possible at all. This is the design, not a shortcut.
- **The "hard parts" framing** (Blueprint §7): lost responses, duplicate STANs, expired holds,
  truncated files, out-of-order reversals, ₹4.20 breaks. The plan below treats each of these as a
  named, tested scenario, not prose.
- **The gap analysis** (Blueprint §8): jPOS is a library not a system; Hyperswitch routes outward;
  ledger projects stop at the ledger; message simulators stop at the message. No free product runs
  the whole lifecycle. The wedge is real.
- **Sequencing the agentic rail last** (Blueprint §4): correct both for standards-maturity reasons
  and narrative reasons (lead with 8583 and settlement in a GP conversation, close with agentic).
- **Credibility artifacts** (Blueprint §12): invariant suite, chaos report, benchmarks, ADRs,
  conformance suite, demo video. All six are gated milestones in §9 of this plan.

### 2.2 Flags and corrections (honest, not fabricated)

1. **Schedule realism.** "Roughly six months part-time" at ~15 h/week (Blueprint §10) is the
   optimistic edge. Per-phase, the thin spots are Phase 1 (hand-rolled codec + Netty + STIP +
   reversal-on-timeout in 4 weeks is aggressive; plan for 5–6) and Phase 5 (streaming features +
   rules DSL + trained model + shadow mode in 3 weeks is aggressive; plan for 4, or cut the ML
   model to a stretch goal). Solo side projects historically run 1.5–2× estimates. The mitigation
   is already built into the blueprint — every phase ends demoable — so slippage costs scope, not
   coherence. This plan's estimates below carry both the blueprint figure and a realistic figure.
2. **Minor internal inconsistency.** Blueprint §16 tags `v0.1.0-ledger` at end of week 2 while §10
   allots Phase 0 "2–3 weeks." Resolution: the tag gates on the acceptance criteria in §3 Phase 0
   below, not on a calendar week. Take the 3 weeks if the benchmark work needs it.
3. **Standards drift in AP2/x402.** Both are young, fast-moving specs. The blueprint's adoption
   figures (165 M x402 transactions, ~69 k agents, 60+ AP2 collaborators, McKinsey $3–5 T) are
   point-in-time claims that cannot be re-verified from this environment; treat them as directional
   and **re-verify every external number before it appears in a public README**. The Phase 7 design
   hedge: implement "AP2-*style*" mandates against our own frozen, documented mandate schema with an
   adapter layer, so a spec revision costs an adapter, not a rewrite. Same for x402: implement the
   402-flow shape, not a specific SDK's wire format.
4. **jqwik maintenance status.** jqwik is a small-community project with a low bus factor relative
   to JUnit itself. I cannot verify its current maintenance state from here — do so at Phase 0
   close. Mitigation regardless of the answer: keep generators and property definitions in a thin,
   well-isolated test layer over plain JUnit 5, so the invariant suite could migrate to another
   property-testing engine without touching invariant semantics.
5. **Codec correctness without certification.** No real network will certify our 8583 codec. The
   blueprint itself names the mitigation (§8: use message-level simulators as a free correctness
   oracle). This plan hardens that into a Phase 1 workstream: an external-vector corpus
   (published spec examples, cross-checked against third-party decoders where licensing allows),
   plus round-trip property tests. Documented residual risk stays in the risk register (§8).
6. **Serializable throughput ceiling.** `SERIALIZABLE` + retry is the right *correctness-first*
   default (ADR-001), but retry storms on hot merchant accounts are a real ceiling. The Phase 0
   benchmark exists precisely to measure it; Phase 8 load tests re-measure under realistic key
   distribution. Pre-approved escape hatches, in order: (a) reduce contention structurally
   (per-merchant sub-accounts / posting-set batching), (b) targeted `SELECT ... FOR UPDATE` on hot
   aggregates, (c) single-writer per account via queue partitioning when Kafka lands. Never "just
   lower the isolation level" without an ADR and an invariant-suite pass.
7. **Interchange realism.** Real network rate tables are proprietary. Phase 2 models the published
   *structure* (card type × MCC × presence × region) with synthetic-but-plausible rates, and says
   so in the docs. Honesty is the feature; do not imply real Visa/RuPay rates.
8. **Repo location.** This repo is `bhriguuu/bhriguuu` — the GitHub *profile* repo. Fine for the
   build-out; wrong for the public launch (discoverability, stars, issue tracker, the profile README
   collision). Recommendation, recorded in the risk register: **extract to a dedicated `switchyard`
   repo (git history preserved) before Phase 9 launch**, and let the profile README link to it.
9. **Phase 8 is a track, not a phase.** The blueprint says "ongoing from Phase 1" but numbers it
   like a phase. This plan treats chaos/observability as a cross-cutting track with per-phase
   deliverables and a consolidation milestone (§3 Phase 8).

---

## 3. Phase plans

Format per phase: objective · workstreams (numbered; each is issue-granularity) · deliverables ·
acceptance criteria (testable) · dependencies · effort (blueprint / realistic) · definition of
demoable.

The six ledger invariants (Blueprint §10 Phase 0) are referenced throughout as **INV-1…INV-6**:

| ID | Invariant |
|---|---|
| INV-1 | Every transaction's debits equal its credits |
| INV-2 | Summed across all accounts, the system nets to zero |
| INV-3 | No posting is ever updated or deleted |
| INV-4 | Replaying the same idempotency key N times produces exactly one set of postings |
| INV-5 | Replaying the event log from genesis reproduces byte-identical balances |
| INV-6 | Available = posted − active holds; never negative on a debit-normal account |

### Phase 0 — The Ledger *(in flight)*

**Objective.** A correct, concurrent, append-only double-entry ledger with holds, idempotency, and
the six invariants property-tested in CI (Blueprint §10 Phase 0, §16).

**Workstreams.**

1. **W0.1 — Monorepo scaffold.** Gradle Kotlin-DSL multi-module root; `services/ledger` module;
   shared build conventions (Java 21 toolchain, Spotless/Checkstyle, dependency locking);
   root `compose.yaml` with Postgres 16.
2. **W0.2 — Schema v1 (Flyway).** `accounts`, `ledger_transactions`, `postings`, `holds`,
   `idempotency_keys`. Money as `bigint` minor units + `char(3)` ISO 4217. Account normality
   (debit/credit) as a column, not convention.
3. **W0.3 — DB-level enforcement.** Append-only triggers rejecting `UPDATE`/`DELETE` on
   `postings` and `ledger_transactions`; deferred constraint trigger asserting per-transaction
   balance at commit; check constraints (non-zero posting amounts, currency match to account).
4. **W0.4 — Posting engine.** `postTransaction` under `SERIALIZABLE` with bounded exponential
   retry on SQLSTATE `40001`; retry metrics exposed.
5. **W0.5 — Holds.** Place/release/expire/capture-consume semantics; available-balance
   computation; rejection of debits that would take available negative on debit-normal accounts.
6. **W0.6 — Idempotency.** Unique key per logical operation; replay returns the original result;
   concurrent duplicate submissions produce exactly one posting set (unique-constraint race
   resolved, not "checked then inserted").
7. **W0.7 — Property suite.** jqwik generators for random interleavings of
   auth-hold / capture / reversal / refund across random account graphs; assert INV-1…INV-6 after
   every generated run and after replay.
8. **W0.8 — Concurrency hammer.** 100 virtual threads hammering one account: no lost updates, no
   negative available balance, retries observed and bounded (Blueprint §16 week 2).
9. **W0.9 — Thin REST API.** Create account, post transaction, place/release hold, read balances,
   read transaction with postings. OpenAPI spec committed (other services and the dashboard build
   against it).
10. **W0.10 — CI.** GitHub Actions: build, unit + property tests against a Postgres 16 **service
    container**, invariant suite as a named required check.
11. **W0.11 — ADRs.** 000 (record decisions), 001 (serializable isolation), 002 (append-only
    corrections), 003 (minor-unit money) — already scoped; confirm they land with the code.
12. **W0.12 — Benchmark.** Serializable-vs-optimistic comparison harness; publish numbers +
    methodology (see §6.5).

**Deliverables.** Running ledger service in Compose; migrations; invariant suite; CI green; ADRs
000–003; benchmark note.

**Acceptance criteria.**

- All six invariants pass as CI property tests (≥1,000 generated cases each locally; a smaller
  bounded profile in CI with a nightly full run).
- A direct SQL `UPDATE postings ...` fails with the trigger error; an unbalanced transaction fails
  at commit, not at insert.
- Hammer test passes 20 consecutive runs.
- Replay-from-genesis reproduces byte-identical balances (INV-5) on a seeded 10k-transaction log.
- `docker compose up` + one curl posts a balanced transaction.
- Tag `v0.1.0-ledger`.

**Dependencies.** None. **Effort.** 2–3 weeks (blueprint) / 3 weeks (realistic).

**Definition of demoable.** Terminal demo: post transactions, attempt an unbalanced one (rejected
at commit), attempt an update (rejected by trigger), place a hold, show available vs posted, replay
the log, run the invariant suite live.

---

### Phase 1 — The Authorization Switch

**Objective.** A hand-rolled ISO 8583 codec and a Netty TCP switch that routes by BIN to simulated
issuers, holds funds on the ledger, deduplicates by STAN/RRN, reverses on timeout, and stands in
when an issuer is down (Blueprint §10 Phase 1 — "the single highest-value phase").

**Workstreams.**

1. **W1.1 — `packages/iso8583` codec library.** Pure-Java module, zero Spring dependency. MTI;
   primary/secondary bitmaps; field definitions for DE2, DE3, DE4, DE7, DE11, DE18, DE22, DE37,
   DE38, DE39, DE41, DE42, DE49, DE55 (TLV); fixed/LLVAR/LLLVAR; BCD and ASCII encodings;
   pack/unpack symmetry.
2. **W1.2 — Codec verification.** (a) Property test: `unpack(pack(m)) == m` over generated
   messages; (b) external-vector corpus: published spec examples and hex dumps, cross-checked
   against a third-party decoder where licensing allows (Blueprint §8's "free correctness oracle");
   (c) negative corpus: malformed bitmaps, truncated fields, bad lengths — must fail loudly and
   specifically.
3. **W1.3 — Netty acceptance gateway.** TCP listener, 2-byte length-prefixed framing, virtual
   threads for business logic off the event loop, connection lifecycle metrics, `0800/0810` echo.
4. **W1.4 — BIN routing.** Routing table (Postgres-backed, cached) mapping BIN ranges → network →
   issuer endpoint; unknown BIN → `14 invalid card number` path defined.
5. **W1.5 — `services/network-sim`.** Passes messages switch↔issuer, adds simulated hop latency,
   and hosts fault-injection hooks (drop response, delay, duplicate) — the seed of the chaos
   harness (Phase 8 track).
6. **W1.6 — `services/issuer-sim`.** Three issuer personalities with configurable balances; the
   deterministic test-card table from Blueprint §3 (`4111…1111` approve, `…0002` → 05, `…9995` →
   51, `…0069` → 54, `…0119` → 91 timeout, `…0259` approve-then-dispute, `…1976` approve-then-drop-
   response) implemented as issuer behavior.
7. **W1.7 — Idempotency at the wire.** Duplicate `0100` with identical STAN+RRN+DE7 window →
   return cached response, no second hold (the Blueprint §7 duplicate-STAN question, answered).
8. **W1.8 — Reversal handling.** `0400/0410` full and partial; **reversal-on-timeout**: if no
   issuer response within the SLA, emit `0400` and release the hold — a lost response never
   becomes a double charge.
9. **W1.9 — Stand-in processing (STIP).** On issuer-down: local decision against floor limits and
   per-card risk caps; queue an advice (`0420`-style) in a **Postgres transactional outbox**
   (Kafka deliberately not yet present — see §4.3); replay advices on issuer recovery; ADR-005
   documents STIP limits.
10. **W1.10 — Ledger integration.** Approve → place hold; reversal → release; decline → no ledger
    effect. Switch is stateless with respect to money: the ledger is the source of truth.
11. **W1.11 — Message journal.** Every message persisted with raw hex + decoded fields + timings
    per hop — the data source for the switch-ops console (Blueprint §2 "six screens").
12. **W1.12 — ADR-004** (hand-rolled codec over jPOS) and **ADR-005** (STIP limits and why).

**Deliverables.** Codec library + test corpus; switch, network-sim, issuer-sim services in Compose;
message journal; ADRs 004–005.

**Acceptance criteria.**

- Codec round-trip property green; external-vector corpus green; negative corpus green.
- End-to-end: `0100` in → `0110` out with correct DE39 for every test card in the table.
- Duplicate-STAN test: two identical `0100`s → one hold, identical responses.
- Timeout test: issuer silent 31 s → stand-in or decline per config, `0400` emitted, hold
  released, INV-1…INV-6 still green.
- Drop-response test (`…1976` card): issuer approves, response lost → automatic reversal; ledger
  shows zero net effect. **This is the flagship test.**
- STIP: issuer down → local approve under floor limit; on recovery, advice replayed exactly once
  (outbox dedup proven).
- Sustained smoke load (e.g., 50 TPS for 10 min) with zero invariant violations.
- Tag `v0.2.0-switch`.

**Dependencies.** Phase 0 (ledger API + invariant suite). Codec library (W1.1–W1.2) has **no**
dependencies and can start before Phase 0 closes (see §7).

**Effort.** 4 weeks (blueprint) / 5–6 weeks (realistic).

**Definition of demoable.** Send a `0100` from a CLI/virtual terminal; watch the message journal
show raw hex beside decoded fields; kill the issuer container mid-flight; watch STIP approve and
the advice replay on recovery; run the drop-response card and show the ledger unharmed.

---

### Phase 2 — Capture, Clearing & Settlement

**Objective.** The slow half of the ₹500 story (Blueprint §2, §10 Phase 2): batch capture, clearing
files, interchange, MDR, netting, T+1/T+2 payouts — all posted to the ledger.

**Workstreams.**

1. **W2.1 — Business clock.** A simulated-time service (`POST /clock/advance?days=2`, Blueprint §3
   item 5) that all time-dependent services consult. Introduced here because settlement is the
   first phase where elapsed business days matter. Design rule: services take time from the clock
   interface everywhere; wall-clock is just the default implementation.
2. **W2.2 — Capture & batching.** Capture against existing holds (full/partial), terminal
   batch-out, cutoff windows per merchant; expired-hold policy (the Blueprint §7 "who eats it"
   question) defined and tested.
3. **W2.3 — Clearing file format.** A documented, versioned fixed-width record format (own spec,
   Base II-*shaped*, honestly labeled as such): header/detail/trailer with counts and hash totals —
   trailer totals are what make truncation detectable (Phase 8 scenario 4).
4. **W2.4 — Clearing generation & ingestion.** Acquirer side generates; network-sim "clears" and
   returns issuer-side files; ingestion validates trailer totals and rejects/quarantines partials.
5. **W2.5 — Interchange engine.** Rate tables keyed by card type (debit/credit/rewards/commercial)
   × MCC × card-present/CNP × region; synthetic-but-structurally-real rates (see §2.2 flag 7);
   MDR = interchange + network assessment + acquirer markup, itemized per transaction.
6. **W2.6 — Netting & settlement positions.** Net position per merchant and per simulated issuer;
   settlement postings through dedicated clearing/suspense accounts so INV-2 holds at every
   intermediate step.
7. **W2.7 — Payouts.** T+1/T+2 payout file generation, funding postings, merchant payout ledger
   entries; fee breakdown persisted for the merchant dashboard.
8. **W2.8 — Kafka introduction.** Redpanda (Kafka-API) enters Compose. First real consumers:
   capture/clearing lifecycle events and the advice/outbox stream migrated from the Phase 1
   Postgres outbox. ADR-006: why Kafka now and not earlier (see §4.3).
9. **W2.9 — ADR-007:** clearing-file design and expired-hold policy.

**Deliverables.** `services/settlement`; clearing file spec doc; interchange rate tables (seeded);
business clock; Kafka in Compose; ADRs 006–007.

**Acceptance criteria.**

- End-to-end: authorize → capture → advance clock 2 days → clearing → settlement → payout; the
  merchant's ledger shows gross − MDR, and every fee leg is itemized and sums exactly (₹500 in,
  ₹490 out, ₹10 explained — Blueprint §2).
- Netting property test: sum of payouts + fee accounts + issuer positions = sum of cleared
  amounts, per currency, always (this is the phase's added invariant, INV-S1).
- Truncated clearing file → quarantined, nothing posted, alert raised.
- Replaying a clearing file is idempotent (INV-4 extended to file ingestion).
- Holds released or consumed by capture; no orphan holds after settlement (INV-6 preserved).
- Tag `v0.3.0-settlement`.

**Dependencies.** Phases 0, 1. **Effort.** 3 weeks (blueprint) / 3–4 weeks (realistic).

**Definition of demoable.** Tap a card, advance the clock two days, and walk the money: hold →
capture → clearing record → net position → payout, with the fee breakdown on screen.

---

### Phase 3 — Reconciliation & Breaks

**Objective.** Three-way match — switch auth journal vs clearing file vs simulated bank
statement — with every discrepancy classified, aged, and either auto-resolved or queued
(Blueprint §10 Phase 3). Blueprint checkpoint: *stop here and it's a top-1% project.*

**Workstreams.**

1. **W3.1 — Bank-statement simulator.** Network-sim/settlement emit a "bank statement" for payout
   funding, with injectable imperfections (late file, missing line, amount off by ₹4.20, FX
   rounding).
2. **W3.2 — Matching engine.** Three-way matcher keyed on RRN/batch/payout references; tolerance
   windows; deterministic match precedence rules, documented.
3. **W3.3 — Break classification.** Taxonomy: missing-in-clearing, missing-in-statement,
   duplicate, amount mismatch, timing difference, FX rounding (Blueprint §10 Phase 3 list).
   Every break carries evidence links to the three source records.
4. **W3.4 — Auto-resolution rules.** Mechanical fixes (timing within window, rounding within
   tolerance) auto-close with an audit trail; everything else enters an aging queue with SLA
   timers driven by the business clock.
5. **W3.5 — Breaks API + console data.** Queue, drill-down (which of the three records disagrees
   and by how much), aging buckets, resolution actions — the reconciliation console's backend
   (Blueprint §2).
6. **W3.6 — Recon invariant.** INV-R1: after a recon run, every cleared transaction is matched,
   broken, or in-window pending — no silent unknowns. Property-tested with generated imperfection
   sets.

**Deliverables.** `services/recon`; break taxonomy doc; breaks API; recon invariant in CI.

**Acceptance criteria.**

- Clean day reconciles to zero breaks.
- Each injected imperfection type produces exactly the expected break class (golden tests).
- The ₹4.20 demo: inject a one-line statement discrepancy; the break appears, drill-down names the
  disagreeing record (Blueprint §7's last question, answered on screen).
- Auto-resolution never closes a break without a recorded rule + evidence.
- Tag `v0.4.0-recon`.

**Dependencies.** Phase 2. **Effort.** 2 weeks (blueprint) / 2–3 weeks (realistic).

**Definition of demoable.** Run a settlement day with three injected faults; show the breaks queue
catch all three; trace one to its disagreeing record; auto-resolve the rounding break.

---

### Phase 4 — Disputes & Chargebacks

**Objective.** The full dispute lifecycle with correct ledger movements at every stage
(Blueprint §10 Phase 4).

**Workstreams.**

1. **W4.1 — Dispute state machine.** Retrieval request → chargeback → representment →
   pre-arbitration → arbitration; explicit terminal states; illegal transitions rejected.
2. **W4.2 — Reason codes.** A modeled reason-code set (own taxonomy, network-*shaped*), each with
   evidence requirements and SLA windows.
3. **W4.3 — SLA clocks.** Deadline enforcement off the business clock; missed deadline → automatic
   liability assignment (acquirer liability window modeled explicitly).
4. **W4.4 — Ledger choreography.** Provisional debit on chargeback, re-credit on successful
   representment, write-off paths — every stage a balanced transaction through dispute suspense
   accounts; INV-D1: any dispute's lifecycle postings net to zero across its accounts at terminal
   state.
5. **W4.5 — Evidence packets.** Structured evidence records; **mandate-hash slot reserved now**
   (empty until Phase 7) so the agentic-rail linkage (Blueprint §4) needs no schema change later.
6. **W4.6 — Trigger card.** `4000 0000 0000 0259` auto-raises a dispute post-settlement
   (Blueprint §3 table), driving the whole lifecycle in demo.
7. **W4.7 — Disputes API + inbox data** for the merchant dashboard.

**Deliverables.** `services/disputes`; state-machine + reason-code doc; INV-D1 in CI.

**Acceptance criteria.**

- Property test: random walks through the state machine never reach an inconsistent ledger state;
  INV-D1 holds at every terminal state.
- SLA breach → correct automatic liability posting.
- `…0259` card end-to-end: approve → settle → dispute → representment → resolution, ledger
  balanced throughout.
- Tag `v0.5.0-disputes`.

**Dependencies.** Phases 0, 2 (settlement provides the disputable transactions); Phase 3 useful
but not required. **Effort.** 2 weeks (blueprint) / 2–3 weeks (realistic).

**Definition of demoable.** The four-second chargeback (Blueprint §3): run the dispute card,
advance clocks, watch money move back and forth with every posting visible in the ledger explorer.

---

### Phase 5 — Risk & Fraud Decisioning

**Objective.** Inline risk decisioning under a hard 50 ms budget, with velocity features, a rules
DSL, shadow mode, and full explainability (Blueprint §10 Phase 5).

**Workstreams.**

1. **W5.1 — Redis introduction.** Redis enters Compose here (first genuine need: sliding-window
   counters — see §4.3). Velocity features: count/amount by card, merchant, terminal, IP over 1
   min/1 h/24 h windows.
2. **W5.2 — Rules DSL.** Declarative rules (JSON/YAML-based expression tree; a parser generator is
   over-engineering here) with priorities and actions (approve/decline/review/step-up); versioned
   rule sets; hot reload.
3. **W5.3 — Decision service.** Called inline by the switch pre-forwarding; hard 50 ms budget with
   a fail-open-vs-fail-closed policy per merchant risk tier (documented in ADR-008).
4. **W5.4 — Shadow mode & champion/challenger.** Candidate rule sets/models score every
   transaction without affecting outcomes; divergence reports.
5. **W5.5 — Model (stretch).** Gradient-boosted model trained on synthetic labeled data —
   *honestly labeled as synthetic*; the pipeline and champion/challenger plumbing are the point,
   not the AUC. If time-boxed out, ship rules-only and say so.
6. **W5.6 — Explainability & audit.** Every decision persists: verdict, fired rules, feature
   values, model score, latency — immutable (same append-only pattern as the ledger). "Regulators
   require the reason, not just the verdict" (Blueprint §10 Phase 5).
7. **W5.7 — 3-D Secure step-up simulation.** Step-up outcome path wired into the auth flow.

**Deliverables.** `services/risk`; rules DSL doc; decision audit store; latency benchmark; ADR-008.

**Acceptance criteria.**

- p99 decision latency < 50 ms under Phase 8 load profile, measured with the §6.5 methodology.
- Budget exhaustion triggers the documented fail-open/closed policy — proven by a chaos test.
- Shadow decisions never alter outcomes (asserted in tests).
- Every decision reproducible from its audit record (re-run rules on stored features → same
  verdict).
- Tag `v0.6.0-risk`.

**Dependencies.** Phase 1 (inline hook); Phase 8 track (load rig for the latency claim).
**Effort.** 3 weeks (blueprint) / 4 weeks realistic, or 3 with W5.5 deferred.

**Definition of demoable.** Fire a velocity attack (20 auths, same card, 60 s) and watch the rule
trip mid-stream; show the decision audit explaining exactly why; flip a challenger ruleset into
shadow and show the divergence report.

---

### Phase 6 — Tokenization & PCI Posture

**Objective.** PAN confinement: a vault with envelope encryption, format-preserving tokens, key
rotation, and a scope-reduction story (Blueprint §10 Phase 6).

**Workstreams.**

1. **W6.1 — `services/vault`.** Tokenize/detokenize API; PAN stored only here, envelope-encrypted
   (DEKs wrapped by a simulated-KMS KEK).
2. **W6.2 — Format-preserving tokens.** Tokens that pass Luhn and preserve BIN-range routability,
   from a reserved non-card range; deterministic per PAN per merchant scope.
3. **W6.3 — Simulated KMS.** Key hierarchy, wrap/unwrap API, audit log. Honest naming: `kms-sim`.
4. **W6.4 — Key rotation.** Rotate KEK without re-encrypting all DEKs (envelope pattern proven by
   test); DEK re-wrap as background job.
5. **W6.5 — PAN-boundary refactor.** Switch and everything downstream carry tokens only; DE2
   tokenized at the acceptance gateway; grep-style CI check (and log scrubber) asserting no PAN
   pattern appears outside the vault module's code/logs.
6. **W6.6 — Network token simulation.** Issuer-scoped network tokens alongside acquirer tokens.
7. **W6.7 — Scope-reduction diagram.** Which services are in PCI scope and which are deliberately
   not (Blueprint §10 Phase 6 — "an interview weapon"). Lives in docs.
8. **W6.8 — Security review gate.** Run the repo `security-review` skill on the vault + gateway
   diff before merge (see §7.3).

**Deliverables.** Vault + kms-sim services; scope diagram; rotation runbook; ADR-009 (FPE approach
and its limits — if a vetted FPE library is unavailable, use random-index tokens and document why,
rather than hand-rolling FF1/FF3 crypto).

**Acceptance criteria.**

- PAN round-trip only via vault API; CI boundary check green across the whole compose stack under
  load (no PAN in any other service's DB, logs, or Kafka topics).
- KEK rotation completes with zero detokenization downtime (test proves old-DEK unwrap during
  re-wrap window).
- Auth flow works end-to-end on tokens with unchanged DE39 outcomes.
- Security-review findings triaged to zero criticals.
- Tag `v0.7.0-vault`.

**Dependencies.** Phase 1 (gateway integration point). **Effort.** 2 weeks (blueprint) / 2–3 weeks
(realistic).

**Definition of demoable.** Tokenize a card; show the switch's database and logs containing only
tokens; rotate the KEK live while auths continue; show the scope diagram.

---

### Phase 7 — Modern Rails *(the differentiator)*

**Objective.** ISO 20022 bridge, pay-by-bank, AP2-style mandates, x402 (Blueprint §10 Phase 7, §4).

**Workstreams.**

1. **W7.1 — `packages/iso20022` codec.** pacs.008 (credit transfer) and pacs.002 (status) subset;
   XML schema-validated; same pure-library discipline as the 8583 codec.
2. **W7.2 — 8583⇄20022 translator.** Bidirectional field mapping with an explicit, versioned
   mapping table.
3. **W7.3 — Conformance suite.** Round-trip property tests on non-lossy fields; golden corpus of
   message pairs; **a lossy-fields manifest documenting honestly what cannot survive the round
   trip and why** (Blueprint §12 item 5).
4. **W7.4 — Pay-by-bank acceptance.** pacs.008 in at the gateway → instant settlement against the
   same ledger (no clearing delay), demonstrating why A2A economics differ (Blueprint §6).
5. **W7.5 — Mandate schema + verification.** Intent and cart mandates: spend cap, merchant
   allowlist, expiry, nonce, user-key signature (Ed25519). Own frozen schema, AP2-*style*, with an
   adapter seam for spec drift (§2.2 flag 3). Switch verifies the five checks pre-auth
   (Blueprint §4): signature, cap, allowlist, expiry, nonce-unused.
6. **W7.6 — Mandate ⇄ dispute linkage.** Mandate hash recorded in the authorization; surfaces in
   the Phase 4 evidence packet slot (reserved in W4.5). *The agentic rail and the chargeback
   engine become the same story* (Blueprint §4).
7. **W7.7 — x402 endpoint.** A paid API returning HTTP 402 + price; agent pays (simulated
   stablecoin balance on the ledger — a currency code, not a blockchain), retries, gets data.
8. **W7.8 — Stablecoin settlement slice (stretch).** Route a payout slice through the simulated
   stablecoin rail; explicitly optional.
9. **W7.9 — Agent demo client.** Scripted agent that presents a mandate, gets declined
   over-cap/off-allowlist/replayed-nonce, succeeds within constraints, then wins a dispute via the
   mandate hash.
10. **W7.10 — ADR-010** (mandate schema vs live specs; what we track, what we freeze).

**Deliverables.** iso20022 package; translator + conformance suite + lossy manifest; pay-by-bank
path; mandate verification in the switch; x402 endpoint; agent demo.

**Acceptance criteria.**

- Conformance suite green; lossy manifest complete (every unmapped field listed with reason).
- Mandate negative matrix: over-cap, off-allowlist, expired, replayed-nonce, bad-signature all
  decline with distinct codes; valid mandate authorizes.
- Nonce replay is race-proof (concurrent duplicate presentment → exactly one approval).
- Dispute demo: merchant presents mandate hash as evidence → representment succeeds.
- x402 flow: 402 → pay → 200, with ledger postings for the micropayment.
- Tag `v0.8.0-rails`.

**Dependencies.** Phases 1, 2, 4 (linkage), 6 (gateway shape). **Effort.** 3–4 weeks (blueprint) /
4–5 weeks (realistic; W7.8 first to be cut).

**Definition of demoable.** The closing act of the GP narrative (Blueprint §4 sequencing): agent
buys within a mandate, gets stopped outside it, and the mandate wins the chargeback. Plus: one
transaction shown as 8583 and as pacs.008, with the lossy fields called out.

---

### Phase 8 — Chaos & Observability *(cross-cutting track, consolidated here)*

**Objective.** Convert "impressive" to "credible" (Blueprint §10 Phase 8): a chaos harness that
injects the blueprint's six failures (plus additions), asserts all invariants after each, and
publishes honest performance numbers.

**Track rule.** Every phase from 1 onward ships its own fault hooks (W1.5, W2.4, W3.1, W5.3…).
This phase consolidates them into one control plane and closes the report.

**Workstreams.**

1. **W8.1 — Chaos control API.** One API (and panel) to arm scenarios: per-issuer timeout, drop
   rate, duplicate rate, file corruption, partition, clock skew (Blueprint §3 item 4).
2. **W8.2 — Scenario suite.** The blueprint six, as automated CI-runnable scenarios:
   1. Issuer approves, response packet dropped.
   2. Duplicate `0100`, identical STAN and RRN.
   3. Reversal advice arriving before its original.
   4. Clearing file truncated mid-record.
   5. Network partition between switch and ledger.
   6. Clock skew across services.
   Additions (this plan): 7. issuer *flapping* (rapid up/down) during STIP advice replay;
   8. duplicate clearing file ingested twice; 9. Kafka broker outage mid-settlement (outbox/
   consumer recovery); 10. ledger failover / connection-pool exhaustion under auth load;
   11. concurrent idempotency-key collision storm; 12. hold-expiry racing capture.
3. **W8.3 — Post-scenario invariant assertion.** After every scenario: INV-1…6, INV-S1, INV-R1,
   INV-D1 all green, automatically. This is the suite's whole point.
4. **W8.4 — Observability.** Prometheus metrics + Grafana boards in Compose: auth rate, decline
   mix, p50/p99 per hop, STIP activations, retry (40001) rate, breaks aging, dispute SLAs;
   structured logs with correlation IDs (STAN/RRN) end-to-end.
5. **W8.5 — Load rig + benchmarks.** Constant-arrival-rate generator, §6.5 methodology; publish
   TPS at latency SLO and the serializable-retry curve.
6. **W8.6 — Chaos report.** `docs/chaos-report.md`: each scenario, injection method, observed
   behavior, invariant results (Blueprint §12 item 2).

**Deliverables.** Chaos control plane + panel; 12-scenario suite in CI (nightly full, PR subset);
Grafana boards; benchmark report; chaos report.

**Acceptance criteria.**

- All 12 scenarios pass with zero invariant violations, in CI, unattended.
- Scenario 1 (the flagship): provably zero net customer impact — this is the README's headline
  claim, backed by a linked CI run.
- Benchmarks published with methodology + hardware disclosure; numbers reproducible ±10 % across
  three runs.
- Tag `v0.9.0-chaos` (consolidation milestone; the track itself never closes).

**Dependencies.** Rolling from Phase 1; consolidation needs Phases 1–4 minimum.
**Effort.** ~1 week per phase amortized + 2 weeks consolidation.

**Definition of demoable.** The five-minute demo video's spine (Blueprint §12 item 6): tap →
authorize → kill issuer → STIP → recover → reconcile the break — narrated by the Grafana boards.

---

### Phase 9 — Developer Surface

**Objective.** Make it useful to everyone (Blueprint §10 Phase 9): the polished sandbox,
deterministic test cards as documented API, control/reset/time APIs, webhooks, replay, docs, and
the public launch.

**Workstreams.**

1. **W9.1 — Compose polish.** One command, ordered healthchecks, seeded world: merchants,
   terminals, cardholders, issuers, and 90 days of back-dated activity so every dashboard has
   content at boot (Blueprint §3 item 2). Document RAM/CPU footprint; provide a `compose --profile
   core` slim profile (switch+ledger+sims only) for CI consumers.
2. **W9.2 — Control API consolidation.** One documented surface for: scenario injection (chaos),
   clock advance, reset-to-clean (Blueprint §3 items 4–6). Reset restores a named snapshot in
   seconds, so tests stay independent.
3. **W9.3 — Test-card contract.** The §3 card table published as the product's API, with a
   conformance test users can run against their own integration.
4. **W9.4 — Webhook simulator.** Outbound events (auth, capture, payout, dispute) with signing,
   retries, and a local inspector; "replay this failure" button re-fires any journaled scenario.
5. **W9.5 — Docs site.** Quickstart (<10 min to first approved auth), architecture tour, the money
   walk-through, per-service docs, ADR index, honest-limitations page (what this is not:
   Blueprint §3 "the honest version first").
6. **W9.6 — Repo extraction.** Move to a dedicated `switchyard` repo with history; profile README
   points at it (§2.2 flag 8, risk R6). Do this **before** any launch link circulates.
7. **W9.7 — Launch collateral.** Five-minute demo video (Blueprint §12 item 6); "I built a card
   network on my laptop" series, one post per phase (Blueprint §12).
8. **W9.8 — Hosted sandbox (stretch).** Explicitly optional: it adds recurring cost and ops burden
   to a solo maintainer; the Compose story must stand alone. If done: one small VM, aggressive
   reset schedule, no signup-gated features.

**Deliverables.** Seeded Compose distribution; control API; docs site; conformance kit; video;
extracted public repo.

**Acceptance criteria.**

- Fresh machine: `docker compose up` → first approved auth in under 10 minutes following only the
  quickstart.
- `POST /control/reset` returns a byte-identical seeded state (INV-5 leveraged as the mechanism).
- Every test card behaves per the published table, verified by the shipped conformance kit.
- CI slim profile boots in under 2 minutes.
- Tag `v1.0.0-sandbox`.

**Dependencies.** All prior phases (but a useful subset — cards/clock/reset — should ship
incrementally from Phase 2 onward). **Effort.** 3 weeks (blueprint) / 3–4 weeks (realistic),
excluding W9.8.

**Definition of demoable.** A stranger runs it from the README alone and reproduces the
double-charge protection test on their laptop. That is the product.

---

### Effort roll-up

| Phase | Blueprint | Realistic | Cumulative (realistic) |
|---|---|---|---|
| 0 Ledger | 2–3 wk | 3 wk | 3 wk |
| 1 Switch | 4 wk | 5–6 wk | 8–9 wk |
| 2 Settlement | 3 wk | 3–4 wk | 11–13 wk |
| 3 Recon | 2 wk | 2–3 wk | 13–16 wk |
| 4 Disputes | 2 wk | 2–3 wk | 15–19 wk |
| 5 Risk | 3 wk | 3–4 wk | 18–23 wk |
| 6 Vault | 2 wk | 2–3 wk | 20–26 wk |
| 7 Rails | 3–4 wk | 4–5 wk | 24–31 wk |
| 8 Chaos (consolidation) | ongoing | +2 wk | 26–33 wk |
| 9 Dev surface | 3 wk | 3–4 wk | 29–37 wk |

At ~15 h/week: blueprint says ~6 months; realistic is **7–9 months** for full scope. The Phase 3
stopping point ("top-1% project", Blueprint §10) lands at ~3.5–4 months realistic. Plan reviews at
each tag decide continue/stop against Blueprint §14's ranked fallbacks.

---

## 4. Module & repo topology

### 4.1 Target layout

```
/ (Gradle Kotlin-DSL multi-module root)
├── settings.gradle.kts / build-logic/          # convention plugins
├── compose.yaml                                # full stack; profiles: core | full | ci
├── docs/
│   ├── switchyard-blueprint.md
│   ├── plan/execution-plan.md                  # this file
│   ├── adr/                                    # 000-…
│   ├── specs/                                  # clearing file, mandate schema, card table
│   └── chaos-report.md
├── packages/                                   # pure libraries — no Spring, no I/O
│   ├── iso8583/                                # codec (Phase 1)
│   ├── iso20022/                               # codec (Phase 7)
│   ├── common/                                 # Money, currency, IDs, clock interface, result types
│   └── testkit/                                # jqwik generators, invariant assertions, golden-file utils
├── services/                                   # Spring Boot apps, one DB schema each
│   ├── ledger/        (Phase 0)
│   ├── switch/        (Phase 1)
│   ├── network-sim/   (Phase 1)
│   ├── issuer-sim/    (Phase 1)
│   ├── settlement/    (Phase 2)
│   ├── recon/         (Phase 3)
│   ├── disputes/      (Phase 4)
│   ├── risk/          (Phase 5)
│   ├── vault/         (Phase 6)   # + kms-sim, either submodule or same service
│   └── chaos/         (Phase 8)   # control plane; hooks live in each service
└── apps/
    └── dashboard/     (React + TypeScript, Vite; incremental from Phase 1)
```

Rules:

- **`packages/` modules are pure.** No Spring, no network, no database. This is what makes the
  codecs independently testable, independently delegable (§7), and eventually independently
  publishable to Maven Central.
- **One Postgres instance, one schema per service**, migrations owned by each service's Flyway.
  Services never read another service's schema; they use APIs/events. (Single instance keeps the
  Compose footprint honest; schema-per-service keeps the extraction path open.)
- **`apps/dashboard` is one React app with per-domain routes** (virtual POS, merchant, switch-ops,
  recon, chaos, ledger explorer — the six screens of Blueprint §2), talking only to documented
  REST/WS APIs. It starts in Phase 1 (virtual terminal + switch-ops from the message journal) and
  grows a screen per phase, rather than landing as a Phase 9 monolith.

### 4.2 How `services/ledger` grows into the rest

Phase 0 delivers the root build, conventions, CI, and Compose with one service. Each later phase
adds modules without touching ledger internals: the ledger's REST/OpenAPI contract (W0.9) is the
only coupling surface. `packages/common` is extracted in early Phase 1 from whatever Money/ID types
Phase 0 lands (small, deliberate refactor — first PR of Phase 1).

### 4.3 When Kafka and Redis enter, and why not earlier

| Infra | Enters | First real consumer | Why not earlier |
|---|---|---|---|
| Kafka (Redpanda in Compose) | **Phase 2** (W2.8) | Clearing/settlement lifecycle events; STIP advice stream migrated from the Phase 1 Postgres outbox | Phases 0–1 have exactly one async need (STIP advices), and a transactional outbox in Postgres covers it with fewer moving parts. Adding a broker before a second consumer exists is the "microservices demo where the microservices are the point" trap (Blueprint §15). Compose footprint is an adoption feature. |
| Redis | **Phase 5** (W5.1) | Sliding-window velocity counters under the 50 ms budget | Nothing before Phase 5 needs sub-ms shared counters. Caching BIN tables etc. is fine in-process. |

ADR-006 records the Kafka decision; the Phase 1 outbox is designed with topic-shaped event
payloads so the migration is a transport swap, not a remodel.

---

## 5. Data-model evolution map

Which stores each phase adds, and which invariants each phase must preserve and add. Nothing ever
weakens an earlier invariant; the CI invariant suite is cumulative.

| Phase | New tables (owner schema) | New streams/topics | Invariants preserved | Invariants added |
|---|---|---|---|---|
| 0 | `accounts`, `ledger_transactions`, `postings`, `holds`, `idempotency_keys` (ledger) | — | — | INV-1…INV-6 |
| 1 | `bin_ranges`, `authorizations`, `message_journal`, `stip_advices` + `outbox` (switch); issuer card/balance tables (issuer-sim) | (outbox pattern only) | INV-1…6 (auth = hold only; reversal releases) | INV-A1: at most one net financial effect per (STAN, RRN, acquirer, capture-date window); INV-A2: every timeout path ends in released hold or completed reversal |
| 2 | `captures`, `batches`, `clearing_files`, `clearing_records`, `interchange_rates`, `fee_lines`, `settlement_positions`, `payouts` (settlement); `business_clock` | `capture.events`, `clearing.events`, `advice.stream` | INV-1…6, A1–A2 (capture consumes holds exactly once) | INV-S1: Σ payouts + Σ fee-account credits + Σ issuer positions = Σ cleared, per currency; INV-S2: file ingestion idempotent; INV-S3: no orphan holds post-settlement |
| 3 | `bank_statements`, `statement_lines`, `matches`, `breaks`, `break_events` (recon) | `recon.events` | all above (recon is read-only over sources; resolutions post via ledger API) | INV-R1: every cleared txn is matched ∨ broken ∨ in-window pending; INV-R2: auto-resolutions always carry rule + evidence |
| 4 | `disputes`, `dispute_transitions`, `reason_codes`, `evidence_packets` (with reserved `mandate_hash`), `sla_clocks` (disputes) | `dispute.events` | all above (all money moves are balanced ledger txns) | INV-D1: dispute lifecycle postings net to zero at terminal state; INV-D2: no transition outside the state machine |
| 5 | `rule_sets`, `decisions` (append-only audit), `model_registry` (risk) | Redis sliding windows; `decision.events` | all above (risk never posts) | INV-K1: decision reproducible from audit record; INV-K2: shadow never affects outcomes |
| 6 | `tokens`, `card_data` (encrypted), `keys`, `key_events` (vault) | — | all above | INV-V1: PAN appears in no store/log/topic outside vault schema; INV-V2: every active DEK unwrappable during rotation |
| 7 | `mandates`, `mandate_nonces`, `translation_map_versions`, `x402_invoices` (switch/gateway) | `pacs.inbound` | all above (mandate auth uses same hold path; x402 uses same ledger) | INV-M1: a nonce authorizes at most once (race-proof); INV-M2: translator round-trip lossless on non-manifest fields |
| 8 | `chaos_scenarios`, `injections` (chaos) | `chaos.control` | **all of the above, asserted after every scenario** — that is the phase | — |
| 9 | `webhook_endpoints`, `webhook_deliveries`, `snapshots` (control) | `webhook.events` | all above (reset = restore snapshot, replay verified via INV-5) | INV-P1: reset restores byte-identical seeded state |

---

## 6. Test strategy

### 6.1 The pyramid

| Layer | Tooling | Scope | Runs |
|---|---|---|---|
| Unit + codec vectors | JUnit 5 | Pure logic, `packages/*` | every PR |
| Property/invariant suite | jqwik + Postgres service container | INV-* against real Postgres (triggers matter) | every PR (bounded), nightly (deep) |
| Service integration | Spring Boot test + service container | per-service API contracts | every PR |
| Cross-service E2E | Compose `ci` profile | money walk-throughs, test-card table | every PR (smoke), nightly (full) |
| Chaos scenarios | chaos harness | 12 scenarios of §3 Phase 8 + invariant assertion | PR subset, nightly full |
| Load/benchmark | load rig | TPS, p99, retry curves | on demand + before each tag |

CI constraint honored: Postgres runs as a **GitHub Actions service container**; nothing in the test
stack requires Docker-in-Docker or Testcontainers to be present (Testcontainers may be used
locally for convenience but is never load-bearing for CI green).

### 6.2 Property tests

The credibility layer (Blueprint §11). Discipline:

- Generators live in `packages/testkit`, shared across services (accounts graphs, operation
  interleavings, message fuzz, imperfection sets for recon).
- Every invariant is a named property with a stable ID (INV-1…), referenced in CI output and the
  README badge. Failure artifacts persist the shrunken counterexample and the DB state dump.
- jqwik isolation hedge per §2.2 flag 4: properties call plain-Java assertion helpers so the
  engine is swappable.

### 6.3 Chaos suite

The twelve scenarios (six from Blueprint §10 Phase 8, six added — full list in §3 Phase 8 W8.2),
each: scripted arm → traffic → disarm → **cumulative invariant assertion** → report row. The chaos
report (Blueprint §12 item 2) is generated from CI output, not hand-written.

### 6.4 Conformance suite (8583⇄20022)

- Golden corpus of paired messages, version-controlled under `docs/specs/`.
- Round-trip property on all fields *not* in the lossy manifest; the manifest is itself an input
  to the test (a field can only be lossy if documented — undocumented loss fails the build).
- Negative corpus: schema-invalid pacs, malformed 8583 → specific errors.
- Public runner so users can extend the corpus (Blueprint §12 item 5).

### 6.5 Benchmark methodology (honest laptop numbers)

Published with every number (Blueprint §12 item 3):

1. **Disclose hardware**: CPU model, cores, RAM, storage, OS, whether Docker or bare JVM, power
   profile. Laptop numbers are fine; hidden laptop numbers are not.
2. **Constant-arrival-rate load** (open model), not closed-loop request-response — closed loops
   hide latency under coordinated omission. Record latencies in HdrHistogram.
3. **Report** p50/p95/p99/p99.9 and max, plus the max TPS at which p99 stays under a stated SLO —
   never a bare "X TPS" without its latency condition.
4. **Warmup discarded** (JIT), ≥3 runs, report spread; pin JVM flags; fixed dataset + seed.
5. **Contention disclosure**: key distribution (uniform vs hot-merchant Zipf) stated for every
   ledger number; serializable retry rate reported alongside throughput.
6. Scripts and raw histograms committed; a number that cannot be reproduced from the repo does not
   go in the README.

---

## 7. Delegation map — parallelizing across Claude subagents/skills

### 7.1 Dependency shape

```
packages/iso8583 ──┐
                   ├─→ services/switch ─→ Phase 2 settlement ─→ Phase 3 recon ─→ Phase 4 disputes
services/ledger ───┘         │
issuer-sim / network-sim ────┘ (parallel to switch, joined at integration)
apps/dashboard  ── parallel from Phase 1 (needs only OpenAPI contracts + seeded fixtures)
packages/iso20022 ── parallel any time after conventions exist (Phase 7 consumer)
docs/specs, ADRs, posts ── parallel always
chaos track ── parallel from Phase 1, per-phase hooks
```

### 7.2 Workstream classification

**Independently delegable (own subagent, minimal shared context):**

| Workstream | Needs as context | Notes |
|---|---|---|
| `packages/iso8583` codec (W1.1–W1.2) | Field-definition spec table, test-vector corpus, build conventions | Pure library; zero coupling to Phase 0. Can start *now*, in parallel with Phase 0. |
| `packages/iso20022` codec (W7.1) | Chosen pacs subset + XSDs | Same purity; can be built long before Phase 7 assembles it. |
| `apps/dashboard` screens | OpenAPI specs + seeded JSON fixtures per screen | One subagent per screen is viable (virtual POS, switch-ops, recon, chaos panel, ledger explorer, merchant). Contract-first: fixtures stand in until services exist. |
| `issuer-sim` / `network-sim` (W1.5–W1.6) | Codec artifact + test-card behavior table | Depends on codec only, not on the switch. |
| Interchange rate tables + fee math (W2.5) | Rate-table structure doc | Pure computation module, testable standalone. |
| Bank-statement simulator (W3.1) | Statement format spec | Standalone generator. |
| Rules DSL (W5.2) | DSL spec + decision interface | Pure evaluation engine. |
| Load rig (W8.5) | §6.5 methodology, API surface | Standalone tool. |
| Docs site, blog series (W9.5, W9.7) | This plan + tagged releases | Writing track, always parallel. |

**Serial (single owner, in order):** ledger internals → switch core (W1.3–W1.10) → settlement
engine (W2.2–W2.7) → recon matcher (W3.2–W3.4) → dispute state machine (W4.1–W4.4). These share
the money-model context and each consumes the previous phase's semantics; splitting them across
agents buys conflicts, not speed.

**Serial within phase, parallel across:** chaos hooks ship inside each service's phase, but the
chaos control plane (W8.1) is one owner.

### 7.3 Rules of engagement for subagents

1. **Contract-first.** A subagent building against a service gets its OpenAPI spec + fixtures,
   never the service's source as mutable context.
2. **One module per agent per branch.** No two agents write the same Gradle module concurrently;
   the monorepo makes cross-module compile breaks the integrator's job, caught by CI.
3. **Every phase merge runs the `code-review` skill** on the diff before integration (repo skill;
   findings triaged, not auto-accepted).
4. **`security-review` skill is mandatory** for Phase 6 (vault/KMS/tokenization) and Phase 7
   (mandate signature verification, nonce handling), and advisable for the Netty gateway (W1.3)
   and webhook signing (W9.4).
5. **`dataviz` skill** for every dashboard screen and for benchmark/chaos-report charts — load it
   before any chart code is written.
6. **Subagent context packet** (standard): the blueprint section for the phase, the relevant §3
   phase plan of this document, the invariant list it must not break, the OpenAPI/spec files it
   consumes, and the repo build conventions. Nothing else.
7. **The integrator (main session) owns**: Gradle root, Compose, CI workflows, Flyway migration
   ordering, and tags. Subagents propose migrations; the integrator sequences them.

---

## 8. Risk register — top 10

| # | Risk | L | I | Mitigation |
|---|---|---|---|---|
| R1 | **Scope creep** — ten phases, each spawning "one more feature"; project never reaches a shippable public state | High | High | Phase gates in §9 are hard; stretch items pre-marked (W5.5, W7.8, W9.8) are the first cuts; Blueprint §14 fallback ladder is the pre-agreed descope path; §15 "what not to build" is a checklist at each phase kickoff. |
| R2 | **Codec correctness without network certification** — subtle 8583 encoding bugs undermine the core credibility claim | Med | High | W1.2 external-vector corpus + cross-decoder checks; round-trip properties; negative corpus; document residual risk openly in docs (honesty is the brand); invite corpus contributions post-launch. |
| R3 | **Serializable throughput ceiling** — retry storms on hot accounts make benchmarks embarrassing or force a late redesign | Med | Med | Phase 0 benchmark measures it early; §2.2 flag 6 escape-hatch ladder pre-approved (contention shaping → targeted locking → single-writer partitioning); publish the retry curve rather than hiding it. |
| R4 | **Solo-maintainer burnout** — 7–9 months part-time with no external forcing function | High | High | Every phase demoable and tag-gated (sunk-cost-free stopping points); blog post per phase creates cadence and payoff; delegation map (§7) offloads parallelizable work; the Phase 3 checkpoint is an *honorable* finish line, stated in writing here. |
| R5 | **Standards drift (AP2/x402)** — Phase 7 built against specs that move | High | Med | Build last (Blueprint §4); own frozen mandate schema + adapter seam (W7.5, ADR-010); re-verify all external claims before README publication; the mandate→dispute linkage is spec-independent value. |
| R6 | **Repo is the GitHub profile repo (`bhriguuu/bhriguuu`)** — launch link, stars, issues, and identity collide with the profile README | High | Med | **Recommendation: extract to a dedicated `switchyard` repo, history preserved, before Phase 9 launch (W9.6)** — ideally as early as the v0.4.0-recon tag if anything is shared publicly before then. Profile README then showcases it. |
| R7 | **Schedule optimism** — blueprint's 6 months is the floor, not the estimate | High | Med | §3 carries realistic estimates (7–9 months); continue/stop review at every tag against §14 fallbacks; Phase 3 = complete project on its own. |
| R8 | **Demo/dashboard quality gap** — backend excellence with a weak UI undersells the "six screens" promise (Blueprint §2) | Med | Med | Dashboard grows a screen per phase from Phase 1 (not a Phase 9 cram); `dataviz` skill mandatory; contract-first fixtures let UI work parallelize; the demo video script (W9.7) is written *before* final polish to focus effort on what's shown. |
| R9 | **Compose footprint kills adoption** — by Phase 9 the stack is 12+ containers and a laptop can't run it | Med | Med | Kafka/Redis deferred until genuinely needed (§4.3); one Postgres instance, schema-per-service; `--profile core` slim mode (W9.1); RAM budget tracked in CI (compose boot test); Redpanda over full Kafka locally. |
| R10 | **Misuse/misread as production software** — someone wires real PANs or real flows into it; or supply-chain/security flaws embarrass a security-themed project | Low–Med | High | Honest-limitations page (W9.5) + prominent README stance (Blueprint §3 "the honest version first"); reserved test PANs only, validated at the gateway; `security-review` skill gates on vault/mandate/webhook code; dependency locking + CI vulnerability scanning from Phase 0. |

Watchlist (below top-10): jqwik maintenance status (§2.2 flag 4 — verify at Phase 0 close);
parallel-agent merge conflicts (§7.3 rules exist to prevent); Postgres 16 EOL horizon (non-issue
before v1.0; note for maintenance mode).

---

## 9. Milestones & tags

Every tag requires: CI fully green (cumulative invariant suite + chaos subset), ADRs current, the
phase's "definition of demoable" actually demoed (recorded terminal cast or screen capture kept in
the repo or linked), and a CHANGELOG entry. Additional gates:

| Tag | After | Additional gates |
|---|---|---|
| `v0.1.0-ledger` | Phase 0 | INV-1…6 in CI; hammer test 20× green; serializable-vs-optimistic benchmark note published; ADRs 000–003 merged (Blueprint §16). |
| `v0.2.0-switch` | Phase 1 | Codec vector corpus green; full test-card table behaves per spec; drop-response scenario (flagship) automated and green; ADRs 004–005. |
| `v0.3.0-settlement` | Phase 2 | ₹500→₹490 walk-through demoable end-to-end with clock advance; INV-S1 in CI; clearing-file spec published; ADRs 006–007. |
| `v0.4.0-recon` | Phase 3 | Break taxonomy complete with golden tests; ₹4.20 demo recorded; INV-R1 in CI. **Blueprint checkpoint: complete, defensible project.** Continue/stop review #1. |
| `v0.5.0-disputes` | Phase 4 | `…0259` lifecycle green; INV-D1 in CI; evidence schema includes reserved mandate slot. |
| `v0.6.0-risk` | Phase 5 | p99 < 50 ms proven under load per §6.5; decision audit reproducibility test green; ADR-008. |
| `v0.7.0-vault` | Phase 6 | PAN-boundary CI check green stack-wide; zero-downtime KEK rotation test green; scope diagram published; security-review triaged to zero criticals; ADR-009. |
| `v0.8.0-rails` | Phase 7 | Conformance suite + lossy manifest published; mandate negative matrix green; mandate-wins-dispute demo recorded; ADR-010. |
| `v0.9.0-chaos` | Phase 8 consolidation | All 12 scenarios green in unattended CI; chaos report generated; benchmarks published with methodology; Grafana boards in Compose. |
| `v1.0.0-sandbox` | Phase 9 | Fresh-machine 10-minute quickstart verified by someone other than the author; reset/clock/control APIs documented; conformance kit ships; **repo extracted to dedicated `switchyard` repo (R6)**; demo video published. |

Versioning: pre-1.0, minor = phase, patch = fixes. Post-1.0, semver against the control API and
test-card contract (those are the public API; Blueprint §3 "the table *is* the product's API").

---

## 10. Immediate next-session checklist (picking up after Phase 0 lands)

In order. Items 1–5 are the Phase 0 close-out; 6–10 open Phase 1.

1. **Verify Phase 0 against §3 acceptance criteria** on branch `claude/chat-session-f8rip1`:
   invariant suite green in GitHub Actions (service container, not Testcontainers), append-only
   trigger test, deferred-constraint test, hammer test, replay determinism, ADRs 000–003 present.
   Run the `code-review` skill on the full Phase 0 diff before merge.
2. **Close the benchmark workstream (W0.12)** if not landed: serializable-vs-optimistic numbers
   per §6.5 methodology, committed with scripts and hardware disclosure.
3. **Check jqwik maintenance status** (§2.2 flag 4) and record the finding + hedge in a short note
   appended to ADR-000's index or a new ADR if action is needed.
4. **Tag `v0.1.0-ledger`** once gates in §9 pass. Record the demo (terminal cast).
5. **Update this plan**: mark Phase 0 done, note actual-vs-estimated effort (calibrates every
   later estimate).
6. **Extract `packages/common`** (Money, currency, IDs, clock interface) from ledger internals —
   first PR of Phase 1, integrator-owned (§7.3).
7. **Commit the ISO 8583 field-definition spec** to `docs/specs/iso8583-fields.md` (the DE table
   from Blueprint §10 Phase 1 with encodings/lengths) and seed the external test-vector corpus —
   this is the context packet for the codec subagent.
8. **Launch the codec workstream (W1.1–W1.2) as a delegated subagent** per §7.2 — it needs no
   Phase 0 code, only the spec + conventions.
9. **Start switch-core scaffolding (W1.3–W1.4)** in the main line: `services/switch` module, Netty
   listener with framing, echo (`0800/0810`) round trip as the first E2E test.
10. **Open the dashboard track**: commit the ledger OpenAPI spec as the contract, scaffold
    `apps/dashboard` (Vite + React + TS), and brief a screen subagent on the ledger explorer with
    fixtures — the first of the six screens (Blueprint §2), loading the `dataviz` skill first.

---

*End of plan. Ground truth for scope is the blueprint; ground truth for sequencing and gates is
this document; disagreements between them are resolved by ADR.*
