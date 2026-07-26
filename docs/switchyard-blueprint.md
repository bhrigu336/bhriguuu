# Switchyard — Project Blueprint

*An open-source merchant acquiring stack: ISO 8583 authorization switch, double-entry ledger,
clearing & settlement, disputes, and a modern agentic-commerce rail — packaged as a sandbox
anyone can run.*

Prepared July 2026. Name is a placeholder; rename freely.

---

## 1. The recommendation in one paragraph

Build the layer that sits *underneath* payment products, not another payment product. Specifically:
a working merchant-acquiring stack that takes an ISO 8583 authorization off the wire, routes it to a
simulated card network and issuer, holds funds on a double-entry ledger, captures and clears the
transaction into a settlement batch, calculates interchange, pays out the merchant, survives the
chargeback lifecycle, and reconciles all of it against a bank statement — with deliberate fault
injection proving it stays correct when the network lies to it. Then ship it as a free sandbox other
developers can run to learn and test against, and add an agentic-commerce rail on top as the
forward-looking chapter.

This is recommended over every alternative for one reason above all: **it is a scale model of Global
Payments' actual business.** Not adjacent to it. Not inspired by it. The same nouns, the same
protocol, the same failure modes.

---

## 2. What this actually is

Follow ₹500 through a coffee shop and the whole thing becomes obvious.

You tap your HDFC debit card at a café in Bangalore. Two seconds later the receipt prints. In those
two seconds, five parties talked to each other:

| Party | Who | Their job |
|---|---|---|
| Cardholder | You | Taps the card |
| Merchant | The café | Wants ₹500 |
| **Acquirer** | **Global Payments** | Gave the café its terminal and merchant account. Carries the message, moves the money, eats the risk. |
| Card network | Visa / RuPay | Routes between banks, sets interchange |
| Issuer | HDFC | Holds your money, approves or declines |

### The fast half — two seconds

1. The terminal builds an **ISO 8583 `0100`** message: card number, ₹500, merchant ID, terminal ID.
2. It goes to the **acquirer's switch**, which reads the first six digits and knows this is an HDFC
   card on RuPay.
3. The switch forwards to the network, which forwards to HDFC.
4. HDFC checks balance and fraud rules, approves, and places a **hold** on ₹500. **No money has moved
   yet** — this is the part everyone gets wrong.
5. A `0110` response travels back the same path. Receipt prints.

### The slow half — two days

6. At close of business the terminal **batches out**; the acquirer sends a **clearing file**.
7. The network calculates **interchange** — HDFC keeps ~₹7.50 for carrying the risk.
8. Positions are **netted and settled** between banks.
9. Two days later the café sees **₹490**. The missing ₹10 was interchange + network assessment +
   acquirer markup — which is exactly how Global Payments earns revenue.
10. If you dispute the charge, a **chargeback** drags the money back along the same path, and the
    acquirer is liable if the merchant can't defend it.

**The merchant acquiring stack is the software that does steps 2, 3, 6, 8, 9 and 10.** It is the
machinery between a card tap and a merchant getting paid.

### Do you need real money or real cards?

**No. None of it.** No real cards, no bank partnership, no PCI audit, no licences, no live payments,
not one rupee. You write *both sides* — your own switch and your own simulated network and issuers —
driven by the reserved test card numbers (`4111 1111 1111 1111` and friends) that exist precisely
because they belong to nobody.

This is the design, not a compromise. A flight simulator runs real avionics software against a
simulated sky, and nobody calls it a toy. Your message formats are real ISO 8583, your interchange
maths is real, your settlement timing is real. Only the counterparties are yours — which is what lets
you make an issuer time out on demand, replay two days of settlement in three seconds, and break
things no production system would let you break. It also means you understand *both* halves; someone
employed at a real acquirer only ever sees theirs.

### Is it only for companies?

Be clear-eyed: this is business infrastructure, not a consumer app. Nobody downloads it from an app
store. That isn't a weakness for this goal — Global Payments *is* a B2B infrastructure company, and
speaking infrastructure is the fastest way to be legible to them. But it changes who "the user" is.

### What it looks like — six real screens

- **Virtual POS terminal.** A card reader in the browser. Punch in a test card and an amount, hit pay,
  watch `00 APPROVED` or `51 INSUFFICIENT FUNDS` come back. The demo's opening shot.
- **Merchant dashboard.** What the café owner sees — takings, fee breakdown, payout date, disputes
  inbox. Behaves like Stripe's dashboard.
- **Switch operations console.** The one nobody outside a processor has seen: live message flow, raw
  hex beside decoded ISO 8583 fields, latency per hop, issuer health. This is the screenshot that gets
  the interview.
- **Reconciliation console.** The breaks queue — click a ₹4.20 discrepancy, trace which of three
  records disagrees.
- **Chaos panel.** Toggles: "make this issuer time out", "drop 10% of responses", "truncate the next
  clearing file". Watch it survive.
- **Ledger explorer.** Every posting and hold; drill into any transaction and watch debits and credits
  balance to zero.

It is a genuinely visual, clickable product — not a pile of microservices with a README.

---

## 3. How this was chosen

Seven candidates were scored against seven axes. Scores are 1–5.

| Candidate | GP signal | Depth | Unique | Real use | Feasible | Trend | Demo | **Total** |
|---|---|---|---|---|---|---|---|---|
| **A. Acquiring switch + ledger + settlement** | 5 | 5 | 5 | 4 | 3 | 4 | 4 | **30** |
| B. Real-time fraud decisioning engine | 4 | 4 | 2 | 4 | 4 | 4 | 5 | 27 |
| C. Agentic commerce rail (AP2 / x402) | 2 | 3 | 5 | 3 | 4 | 5 | 4 | 26 |
| D. Reconciliation & breaks engine | 4 | 4 | 4 | 5 | 5 | 2 | 3 | 27 |
| E. ISO 8583 ⇄ ISO 20022 gateway | 5 | 4 | 5 | 4 | 4 | 5 | 2 | 29 |
| F. Payment orchestration / least-cost routing | 4 | 3 | 2 | 4 | 4 | 3 | 4 | 24 |
| G. Offline-first payments (low connectivity) | 3 | 5 | 5 | 5 | 2 | 3 | 4 | 27 |

Candidate A wins outright, and the result is better than the table suggests: **D, E, and C are all
natural modules of A rather than competitors to it.** Reconciliation is a phase. The ISO 20022
translator is a phase. The agentic rail is a phase. Building A gets you the top four ideas in one
codebase with a single coherent narrative, which is worth far more than four disconnected repos.

The two axes where A scores lowest are *feasibility* (3) and *real-world usefulness* (4). Section 8
addresses feasibility with a phased plan where every phase is an honest stopping point. Section 6
addresses usefulness by turning the project into a public good rather than a private demo.

---

## 4. What is actually happening in payments right now

Trends worth building toward, and how each one lands in this project.

**ISO 8583 is not going anywhere, and that is the opportunity.** Interbank messaging completed its
MT-to-MX migration in November 2025 — SWIFT institutions now exchange pacs.008/pacs.009 over FIN+.
Card authorization did not follow. Retail card traffic is still ISO 8583 because it is tuned for
real-time, high-throughput, low-latency authorization in a way XML is not, and the installed base of
terminals and switches is enormous. So the industry is in long coexistence: ISO 20022 on the bank
rails, ISO 8583 on the card rails, and translation between them is a live, funded, unglamorous
problem. Almost no student can speak to this. You can, by writing both codecs and the bridge.

**Agentic commerce arrived faster than anyone modelled.** Google's AP2 launched September 2025 with
60+ collaborators including Mastercard, Amex, PayPal, Adyen, Coinbase and Worldpay, built around
cryptographically signed *mandates* that preserve user intent and assign accountability when an
agent spends money. Coinbase's x402 revives HTTP 402 for machine-to-machine settlement and had
crossed 165 million transactions across ~69,000 active agents by April 2026. McKinsey puts agentic
influence at $3–5T of global commerce by 2030. The engineering question nobody has answered well is
*authorization*: how does a switch decide whether an agent was actually allowed to spend this money?
That is a switch problem, and you will already have a switch.

**Stablecoins became a settlement instrument, not a trade.** Seconds to settle, cents in fees,
same dollar token across chains. Relevant as an alternative settlement rail in your payout phase.

**Real-time account-to-account keeps eating card volume** — UPI, Pix, FedNow, SEPA Inst. Pay-by-bank
is a second acceptance method your switch should support, and it is ISO 20022 natively, which
conveniently reuses the codec from the migration work.

**Everything else is margin engineering**: network tokenization, auth-rate optimization, least-cost
routing, retry cascades, and dispute automation. All CFO-visible, all boring, all extremely
employable.

---

## 5. Why most student fintech projects fail to impress

The typical portfolio contains a wallet app with JWT auth, an expense tracker with charts, a
Stripe-checkout clone, or a "blockchain payment" project. Hiring managers at processors discount all
of these, and the reason is precise: **they model the API surface of payments, not the hard parts.**

The hard parts are the ones money actually breaks on:

- The issuer approved, then the response packet was lost. Did you charge the customer twice?
- A retry arrives with the same STAN. Is it a duplicate or a genuine second purchase?
- An authorization hold expires before capture. Who eats it?
- The clearing file is truncated at 80%. Do you process the partial batch or reject it?
- A reversal advice arrives *before* the original authorization it reverses.
- The merchant's settlement total disagrees with the bank statement by ₹4.20. Find it.

A CRUD wallet answers none of these. A switch has to answer all of them, and the fact that you *know
these are the questions* is itself the strongest signal you can send.

---

## 6. The gap this fills

| What exists | What it is | What it doesn't do |
|---|---|---|
| jPOS | Mature Java ISO 8583 toolkit, ~20 years old | A library, not a system; steep; the actual switch (jPTS) is commercial |
| Hyperswitch | Open-source payment orchestrator (Rust) | Routes *outward* to real PSPs; does not model network, issuer, interchange, or settlement |
| Formance / TigerBeetle / Midaz | Excellent ledgers | Ledger only — no protocol, no clearing, no disputes |
| neaPay · ISO8583Studio · iso8583.info | ISO 8583 message simulators and certification testers | Message-level only, mostly commercial. They encode and decode packets — no ledger, no interchange, no settlement, no disputes. *Useful to you as a free correctness oracle for your codec.* |
| Processor sandboxes | Stripe/Adyen/GP test modes | Closed boxes. You cannot see inside, cannot inject faults, cannot learn the mechanics |

**Nothing free lets a developer run the entire card money lifecycle on a laptop and watch it break.**
That is the wedge. Two real audiences want this:

1. **Engineers learning payments.** Today the only way to understand authorization vs clearing vs
   settlement is to get hired somewhere that does it. That is a genuine barrier and a genuine public
   good to remove.
2. **Teams testing payment integrations.** Everyone needs a fake issuer that can be told to return
   `05 — Do Not Honor`, time out for 31 seconds, or approve and then lose the response.

Positioning line: *"Docker Compose up, and you have a card network."*

---

## 7. Architecture

```
  POS / e-comm SDK ──ISO 8583 (TCP, len-prefixed)──┐
  Pay-by-bank client ──ISO 20022 pacs.008──────────┤
  AI agent ──AP2 signed mandate / x402 HTTP 402────┤
                                                    ▼
                                          ┌──────────────────┐
                                          │  ACCEPTANCE      │  codecs, validation,
                                          │  GATEWAY         │  mandate verification
                                          └────────┬─────────┘
                                                   ▼
                          ┌────────────────────────────────────────┐
                          │            AUTH SWITCH                 │
                          │  BIN routing · risk hook · STIP ·      │
                          │  idempotency (STAN/RRN) · reversals    │
                          └───┬────────────────┬───────────────┬───┘
                              ▼                ▼               ▼
                     ┌──────────────┐  ┌──────────────┐  ┌───────────┐
                     │ TOKEN VAULT  │  │ RISK ENGINE  │  │ SIMULATED │
                     │ envelope enc │  │  <50ms       │  │  NETWORK  │
                     └──────────────┘  └──────────────┘  └─────┬─────┘
                                                               ▼
                                                        ┌───────────┐
                                                        │ SIMULATED │
                                                        │  ISSUERS  │
                                                        └───────────┘
                              ┌──────────────────────────────┐
                              │   DOUBLE-ENTRY LEDGER        │  holds, postings,
                              │   append-only · replayable   │  invariants
                              └──────────────┬───────────────┘
                                             ▼
        ┌────────────┬──────────────┬───────────────┬──────────────┐
        │  CAPTURE   │  CLEARING &  │  DISPUTES /   │ RECONCILIATION│
        │  & BATCH   │  SETTLEMENT  │  CHARGEBACKS  │   & BREAKS    │
        │            │  interchange │  full lifecycle│  3-way match │
        └────────────┴──────────────┴───────────────┴──────────────┘
                                             ▼
                              ┌──────────────────────────────┐
                              │  CHAOS HARNESS · dashboards  │
                              │  timeouts, dupes, partitions │
                              └──────────────────────────────┘
```

---

## 8. Phased roadmap

Estimates assume ~15 hours/week. **Every phase ends at a demoable, resume-able state.** The honest
minimum viable impressive is the end of Phase 3, at roughly three months.

### Phase 0 — The Ledger · 2–3 weeks
Double-entry ledger service. Accounts, postings, transactions that must balance. Append-only and
immutable: corrections are new reversing entries, never mutations. Idempotency keys. Authorization
holds tracked separately from posted balance.

Enforce and property-test these invariants:

1. Every transaction's debits equal its credits.
2. Summed across all accounts, the system nets to zero.
3. No posting is ever updated or deleted.
4. Replaying the same idempotency key N times produces exactly one set of postings.
5. Replaying the entire event log from genesis reproduces byte-identical balances.
6. Available balance = posted − active holds, and never goes negative on a debit account.

Use property-based testing (jqwik) to generate random interleavings of auth / capture / reversal /
refund and assert all six hold. Benchmark serializable isolation against optimistic locking and
publish the numbers.

> *Done rigorously, this phase alone is stronger than most complete student fintech projects.*

### Phase 1 — The Authorization Switch · 4 weeks
**The single highest-value phase. Write the ISO 8583 codec yourself** — do not wrap jPOS. Bitmap
parsing, field definitions, the whole thing.

Message types: `0100/0110` auth request/response · `0200/0210` financial · `0400/0410` reversal ·
`0420` reversal advice · `0800/0810` network management and echo.

Fields that matter: DE2 PAN · DE3 processing code · DE4 amount · DE7 transmission datetime ·
DE11 STAN · DE18 MCC · DE22 POS entry mode · DE37 RRN · DE38 auth code · DE39 response code ·
DE41 terminal ID · DE42 merchant ID · DE49 currency · DE55 EMV data.

Response codes to model: `00` approved · `05` do not honor · `51` insufficient funds · `54` expired
card · `14` invalid card number · `91` issuer unavailable.

Then: Netty TCP listener with length-prefixed framing, BIN routing table, per-issuer connection
pools with timeouts, **stand-in processing** (when the issuer times out, decide locally against floor
limits and risk caps, then send an advice when it recovers), and reversal-on-timeout so a lost
response never becomes a double charge.

### Phase 2 — Capture, Clearing & Settlement · 3 weeks
Batch capture with cutoff windows. Clearing file generation and ingestion. Interchange calculation
driven by real rate-table structure — card type (debit / credit / rewards / commercial), MCC,
card-present vs card-not-present, region. Merchant discount rate = interchange + network assessment +
acquirer markup. Net settlement position per merchant, T+1/T+2 payout file generation, and funding.

### Phase 3 — Reconciliation & Breaks · 2 weeks
Three-way match: switch authorization log vs clearing file vs bank statement. Classify every break —
missing, duplicate, amount mismatch, timing difference, FX rounding. Auto-resolution rules for the
mechanical ones, an aging queue for the rest, and a breaks dashboard.

> **Stop here and you have a top-1% portfolio project.** Everything after this is upside.

### Phase 4 — Disputes & Chargebacks · 2 weeks
Full lifecycle: retrieval request → chargeback → representment → pre-arbitration → arbitration.
Reason codes, evidence packets, SLA clocks with deadline enforcement, and correct ledger movements at
every stage including the acquirer's liability window.

### Phase 5 — Risk & Fraud Decisioning · 3 weeks
Inline with a hard sub-50ms budget. Streaming velocity features in Redis (count and amount by card,
device, merchant, IP over sliding windows). A rules DSL plus a gradient-boosted model. Shadow mode
and champion/challenger so new logic runs without affecting decisions. Full decision explainability
and an immutable audit trail — regulators require the *reason*, not just the verdict. 3-D Secure
step-up simulation.

### Phase 6 — Tokenization & PCI Posture · 2 weeks
Vault with envelope encryption and a simulated KMS. Format-preserving tokens. Network token
simulation. PAN never leaves the vault boundary. Key rotation without re-tokenizing the world. Ship a
scope-reduction diagram showing which services are in PCI scope and which are deliberately not — that
diagram is an interview weapon.

### Phase 7 — Modern Rails · 3–4 weeks *(the differentiator)*
- **ISO 20022 codec** and a bidirectional **ISO 8583 ⇄ ISO 20022 translator**, with a conformance
  test suite proving field-level round-trip fidelity and documenting what is genuinely lossy.
- **Pay-by-bank** acceptance over pacs.008, settling instantly against the same ledger.
- **Agentic commerce.** Implement AP2-style signed mandates: an intent mandate and a cart mandate,
  each carrying a spend cap, merchant allowlist, expiry, and nonce, signed by the user's key. The
  switch verifies the signature and constraints *before* authorizing, and records the mandate hash in
  the authorization for non-repudiation. Add an x402-style HTTP 402 endpoint for machine-to-machine
  micropayments. Optionally settle a slice via stablecoin to demonstrate the alternative rail.

### Phase 8 — Chaos & Observability · ongoing from Phase 1
The chaos harness is what converts this from "impressive" to "credible." Inject:

- Issuer approves, response packet is dropped.
- Duplicate `0100` with identical STAN and RRN.
- Reversal advice arriving before its original.
- Clearing file truncated mid-record.
- Network partition between switch and ledger.
- Clock skew across services.

Assert the six ledger invariants hold after every scenario. Publish authorization-rate dashboards,
decline-reason analytics, p99 latency, and load-test TPS numbers in the README.

### Phase 9 — Developer Surface · 3 weeks
The part that makes it *useful to everyone*: hosted sandbox, test cards that deterministically
trigger specific decline codes, webhook simulator, a "replay this failure" button, and genuinely good
docs. This is what earns adoption rather than just stars.

**Full scope: roughly six months part-time.** Phases 0–3 is about three months and is a complete,
defensible project on its own.

---

## 9. Stack

Chosen partly on merit and partly, deliberately, to match Global Payments' environment.

| Layer | Choice | Why |
|---|---|---|
| Core services | **Java 21 + Spring Boot** | GP is a Java shop. Virtual threads suit a switch beautifully. |
| Wire protocol | **Netty** | Length-prefixed TCP framing, backpressure |
| Ledger store | **PostgreSQL** | Serializable isolation where correctness demands it |
| Streaming | **Kafka** (or Redpanda locally) | Event sourcing, replay, advice queues |
| Cache / velocity | **Redis** | Sliding-window fraud features |
| Testing | **JUnit 5 + jqwik + Testcontainers** | Property tests are the credibility layer |
| Dashboard | **React + TypeScript** | GP uses TS on the front end |
| Analytics | **SQL-heavy, Snowflake-shaped modelling** | GP explicitly favours Snowflake |
| Infra | **Docker Compose → Terraform + one cloud** | Compose is the adoption story |
| CI | **GitHub Actions**, gates on invariant tests | Mirrors Jenkins/GitLab CI practice |

Rust or Go for the switch core is defensible on performance, but Java is the better career play here
and virtual threads close most of the gap.

---

## 10. Making it credible

Ambition is cheap; evidence is not. Ship all six:

1. **Invariant suite** — the six ledger laws, property-tested, run in CI on every commit.
2. **Chaos report** — a document listing each injected failure and the observed behaviour.
3. **Published benchmarks** — TPS and p99 latency, with the methodology, in the README.
4. **ADR log** — `docs/adr/` recording why serializable over optimistic locking, why hand-rolled
   8583 over jPOS, why stand-in has the limits it has. Senior engineers read ADRs first.
5. **Conformance suite** for the 8583⇄20022 translator, with lossy fields documented honestly.
6. **A five-minute demo video** — tap a card, watch it authorize, kill the issuer mid-flight, watch
   stand-in take over, then watch reconciliation catch the break. This is what gets shared.

Write the build up as a public series: *"I built a card network on my laptop."* Each post is
simultaneously marketing, documentation, and interview rehearsal.

---

## 11. Mapping to the Global Payments conversation

When the referral conversation happens, these are the sentences that do the work:

- *"I implemented the ISO 8583 codec from the spec — bitmaps, DE55, reversal advices — rather than
  wrapping jPOS, because I wanted to actually understand the message structure."*
- *"My interchange engine models rate tables by card type, MCC, and presence, then computes MDR as
  interchange plus assessment plus acquirer markup."*
- *"The hardest bug was an approved authorization whose response was lost. I solved it with
  STAN/RRN idempotency plus automatic `0400` reversal on timeout, and I have a chaos test that
  proves no double charge."*
- *"I built stand-in processing with floor limits, because a switch cannot simply fail when an
  issuer is unreachable."*
- *"I wrote the ISO 20022 bridge because card rails aren't migrating soon and translation is where
  the real work is."*

Every one of those maps to a line in a Global Payments job description. That is the entire point of
choosing this project.

---

## 12. If six months is too much

Ranked fallbacks, each genuinely strong:

1. **Phases 0–3 only.** Ledger + switch + settlement + reconciliation. Three months. Still excellent.
2. **Phase 0 + 1 + 8.** Ledger, switch, chaos harness. Six weeks. The purest distributed-systems
   story, and the fastest route to something impressive.
3. **Phase 3 standalone.** A reconciliation and breaks engine. Least glamorous, most immediately
   employable, four weeks.
4. **Phase 7 standalone.** An agentic-commerce authorization gateway. Most novel, most likely to go
   viral, least aligned with GP's core business.

---

## 13. What not to build

- Another Stripe or Razorpay clone — checkout UI over a payments API is not payments engineering.
- Anything whose novelty is "on blockchain" without a settlement reason for it being there.
- A fraud project that is really a Kaggle notebook with an endpoint bolted on.
- A microservices demo where the microservices are the point.
- Anything requiring real card data or real money movement. Simulate everything; that is a feature,
  not a compromise.

---

## 14. First two weeks, concretely

**Week 1** — Repo, Docker Compose skeleton, Postgres schema for accounts and postings. Implement
`postTransaction` with balanced-entry enforcement and idempotency keys. Write invariants 1–4 as
property tests. Get CI green.

**Week 2** — Authorization holds and available-balance semantics. Invariants 5 and 6. Concurrency
test hammering the same account from 100 virtual threads, asserting no lost updates and no negative
balance. Write `ADR-001: why serializable isolation`. Tag `v0.1.0-ledger`.

At the end of week two you have a correct, tested, concurrent double-entry ledger — and every
subsequent phase has something trustworthy to stand on.

---

## Sources

- [Global Payments Developer Portal](https://developer.globalpayments.com/) · [GP Senior SWE role](https://jobs.globalpayments.com/en/jobs/r0070613/senior-software-engineer/)
- [ISO 8583 explained (IR)](https://www.ir.com/guides/introduction-to-iso-8583) · [ISO 8583 vs ISO 20022 (Paragon Edge)](https://www.paragonedge.com/blog/what-is-the-difference-between-iso-8583-and-iso-20022) · [Future of card payments](https://digitalbankexpert.com/2025/04/the-future-of-card-payments-a-comparison-of-iso-8583-and-iso-20022-2)
- [J.P. Morgan ISO 20022 migration guidance](https://www.jpmorgan.com/insights/payments/fx-cross-border/iso-20022-migration) · [Kyriba: what's next in 2026](https://www.kyriba.com/blog/iso-20022-corporate-treasury-2026/) · [Visa: decoding ISO 20022](https://corporate.visa.com/content/dam/VCOM/regional/na/us/sites/documents/veei-whitepaper-decoding-iso-20022.pdf)
- [Agentic commerce protocol comparison](https://appliedtechnologyindex.com/research/2026-comparative-analysis-agentic-commerce-payment-protocols/) · [x402 explainer](https://www.rzlt.io/blog/agentic-payments-2026-x402-explainer) · [AP2, x402 and AI payments](https://www.bitontree.com/agentic-commerce-ai-agents-payments-ap2-x402)
- [jPOS](https://jpos.org/) · [jPTS](https://transactility.com/products/jpts/) · [Hyperswitch](https://hyperswitch.io/)
- [Card network settlement architecture](https://medium.com/@umutt.akbulut/card-network-settlement-a-comprehensive-architectural-operational-and-distributed-systems-2de92a158b37) · [Payment systems architecture 2026](https://www.clearlypayments.com/blog/payment-systems-architecture-2026/) · [Marqeta on clearing & settlement](https://www.marqeta.com/blog/card-program-clearing-and-settlement-how-issuer-processors-manage-fund-flow)
