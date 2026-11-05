# PRD — ESCI Query Rewrite Lab

> Course assignment 04: E-commerce Query Rewriting and Intent Disambiguation
> Status: Draft for alignment (no implementation yet)
> Scope tier: **B (Standard)** — see §10

---

## 1. Overview

**Product name:** ESCI Query Rewrite Lab

**One-liner:** A search-side query rewriting module for e-commerce that decides *whether* and *how* to rewrite a query, grounds the rewrite in the real product catalog, and proves the gain with a fidelity/utility evaluation that is finer-grained than NDCG.

**What this is not:** a general shopping agent, a multi-turn chatbot, a recommender system, or a fine-tuned model.

**Context:** The deliverable is a course assignment, so the graded artifact is not only working code but also a reproducible experiment and a report that answers three research questions.

---

## 2. Problem Statement

E-commerce search queries are often malformed or underspecified:

| Failure mode | Example | Consequence |
|---|---|---|
| Short / broad query | `冲锋衣` | Multiple purchase intents collapse into one ranking |
| Typo / variant | `迪卡农 冲峰衣` | Lexical mismatch, near-zero recall |
| Cross-language mixing | `迪卡侬 冲锋衣 男 waterproof` | Query language ≠ catalog language |
| Strict constraints | `不要入耳式 耳机` | Negation and attributes must be preserved exactly |

Naive LLM rewriting introduces two new problems:

1. **Intent drift** — the rewrite drops hard constraints, flips negation, changes the product category, or invents terms absent from the catalog.
2. **Unattributable gain** — a single aggregate score (e.g., NDCG) cannot tell whether the rewrite recovered exact matches or merely diluted them into substitutes/complements.

---

## 3. Goals and Success Criteria

### 3.1 Delivery goals (must-have)

| ID | Goal | Acceptance |
|---|---|---|
| G1 | Working rewrite pipeline | M0–M3 runnable end-to-end on all data groups |
| G2 | Dual-metric evaluation | Fidelity + utility reported for every (method, group) cell |
| G3 | Multilingual comparison | `us`, `es`, `jp`, plus a code-switching group |
| G4 | Fine-grained attribution | E/S/C/I transition matrix and dilution metrics |
| G5 | Reproducibility | One command reproduces all tables offline (cached LLM outputs) |
| G6 | Demo | CLI demo of 3 failure cases in under 5 minutes |

### 3.2 Research questions (must answer with data)

| ID | Question | Evidence required |
|---|---|---|
| RQ1 | How should semantic fidelity be measured, and how does it trade off against recall gain? | Fidelity metric + human agreement + Pareto curve |
| RQ2 | How does zero-shot rewrite quality degrade across languages and code-switching? | Degradation curves + correlation with catalog vocabulary coverage |
| RQ3 | Can ESCI's four-level labels produce a finer-grained gain attribution than NDCG? | ΔRecall_E, E→S/E→C dilution, transition matrix, NDCG disagreement cases |

### 3.3 Research hypotheses (directional, not guaranteed)

- **H1:** Free LLM rewriting (M1) increases recall but reduces fidelity and increases E→S dilution.
- **H2:** Structured rewriting with routing and gating (M2) recovers fidelity, but non-English locales still degrade due to catalog vocabulary mismatch.
- **H3:** RAG grounding (M3) reduces the degradation most on `jp` and code-switching, where vocabulary mismatch is largest.
- **H4:** NDCG overestimates rewrite gain on a measurable subset of queries where E items are displaced by S/C items.

> Negative or null results are acceptable and must be reported honestly. Delivery acceptance (G1–G6) does not depend on H1–H4 being confirmed.

---

## 4. Users and Use Cases

| User | Need |
|---|---|
| Shopper | Type a short/mixed query and still get the exact product |
| Search engineer | Know whether a rewrite helped, hurt, or did nothing |
| Instructor / TA | Reproduce the experiment and inspect the attribution |

**Primary flow:**

```
query → diagnose → (ground) → rewrite → gate → retrieve → rank → evaluate
```

**Demo flow:** one query at a time, printing each stage and the final Top-10 with ESCI labels.

---

## 5. System Overview

### 5.1 Modules

| Module | Responsibility | Failure if removed |
|---|---|---|
| **Intent / ambiguity router** | Decide whether to rewrite; classify defect type; classify purchase target (core product vs accessory); verify fidelity after rewrite | Good queries get needlessly rewritten; ambiguous queries collapse to one intent; drifted rewrites pass unnoticed |
| **Query rewriter** | Correct typos, align languages, expand synonyms, split sub-intents; emit structured JSON | Typos and cross-language queries fail |
| **RAG grounding + retrieval** | Pre-retrieval supplies real catalog vocabulary; post-rewrite retrieval uses BM25 + dense + RRF with hard filters | Rewriter invents out-of-catalog terms; non-English recall collapses |

### 5.2 Method variants (ablation)

| Variant | Router | RAG grounding | Rewrite | Gate |
|---|---|---|---|---|
| **M0** | ✗ | ✗ | none | ✗ |
| **M1** | ✗ | ✗ | free LLM | ✗ |
| **M2** | ✓ | ✗ | structured | ✓ |
| **M3** | ✓ | ✓ | structured | ✓ |

Optional: **M2b** = M2 without gate, to isolate the gate's contribution.

### 5.3 Gated fallback

Five checks, any failure triggers fallback:

1. Schema valid (JSON, required fields, enum values).
2. Hard constraints preserved (brand, category, gender, numbers, negation) — veto.
3. Semantic entailment above threshold.
4. Decision confidence above threshold.
5. Retrieval sanity: rewrite hit count not far below original.

Fallback ladder: L0 use rewrite → L1 rewrite + original hard filters → L2 dual-query RRF → L3 original query only → L4 ask for clarification.

---

## 6. Data

### 6.1 Sources

- **Primary:** Amazon ESCI (KDD Cup 2023), locales `us`, `es`, `jp`, with E/S/C/I labels.
- **Constructed:** code-switching group derived from ESCI queries (e.g., Chinese/English, Japanese/English, Spanish/English mixing).
- **Optional (Tier C only):** AliExpress or Coveo CDP for external validity.

### 6.2 Sampling (Tier B)

| Group | Queries | Notes |
|---|---|---|
| `us` | 100 | stratified by defect type |
| `es` | 100 | stratified by defect type |
| `jp` | 100 | stratified by defect type |
| `code_switch` | 60–80 | constructed; native fragments preserved |

Within each group, roughly 25% each: `precise_complete`, `typo_variant`, `ambiguous_short`, `strict_constraint`.

### 6.3 Corpus construction

- One index per locale.
- Corpus = union of judged products for the sampled queries (~3k–5k) + ~5k random distractors.
- Judged products keep official E/S/C/I labels; distractors are treated as I and this approximation is disclosed.
- All methods retrieve the same budget (Top-10).

### 6.4 Splits

- `dev` (30%) for prompt/threshold tuning.
- `test` (70%) for reported results.
- Thresholds fixed before the final test run.

---

## 7. Functional Requirements

| ID | Requirement |
|---|---|
| FR1 | Load ESCI data, validate labels, build per-locale corpora |
| FR2 | Build BM25 (Lucene, locale-aware analyzers) and dense indexes |
| FR3 | Decision client with a stable protocol (`state` + typed `questions`), pluggable backend |
| FR4 | Rewriters for M0–M3 emitting a common structured result |
| FR5 | Validator + gate implementing the five checks and fallback ladder |
| FR6 | Hybrid retrieval: BM25 + dense + RRF (k=60) + hard-constraint filters |
| FR7 | Evaluation: fidelity, utility, ESCI fine-grained metrics, confidence intervals |
| FR8 | Report generation: CSV + Markdown + figures |
| FR9 | CLI: `run-experiment`, `search`, `inspect-query` |
| FR10 | Optional lightweight HTTP demo endpoint |

---

## 8. Non-Functional Requirements

| ID | Requirement | Target |
|---|---|---|
| NFR1 | Language/runtime | Java 21, Maven |
| NFR2 | External dependencies | No database, no message queue, no frontend build |
| NFR3 | Reproducibility | Deterministic given cached LLM outputs; fixed seeds |
| NFR4 | Runtime | Full Tier-B matrix under 30 minutes with cache |
| NFR5 | Cost | Under US$2 for a full uncached run |
| NFR6 | Offline mode | Full experiment runs without network using cache |
| NFR7 | Observability | Every stage logged: decision, rewrite, gate, retrieval counts |

---

## 9. Experiment Design

### 9.1 Matrix

4 methods × 4 groups = 16 cells. Each cell reports all metrics with paired bootstrap confidence intervals.

### 9.2 Metrics

**Retrieval baseline:** Recall@10, NDCG@10, MRR.

**Fidelity (RQ1):** constraint preservation rate, entailment score, drift rate, fallback rate, false-block rate, false-pass rate.

**Utility (RQ3):** ΔRecall_E@10, E→S dilution, E→C dilution, 4×4 transition matrix, Win/Tie/Loss.

**Multilingual (RQ2):** per-locale gain, confidence decay, correlation between degradation and catalog vocabulary coverage.

### 9.3 Human validation (RQ1)

- 120 rewritten queries annotated by one annotator (constraint preserved / drifted / conflicted).
- Report agreement (Cohen's κ) between the automatic judge and the human labels.
- If κ < 0.6, revise the rubric and re-run.

### 9.4 Statistical reporting

- Paired comparisons on identical queries and candidate budgets.
- Bootstrap 95% CI for all headline metrics.
- No single-point claims where the E denominator is small.

---

## 10. Scope Tiers

| Tier | Queries | Methods | Report | Human check | Extras |
|---|---|---|---|---|---|
| A (minimum) | 50/locale | M0/M1/M3 | 10 pages | none | — |
| **B (selected)** | **100/locale + 60–80 CS** | **M0–M3** | **15–20 pages** | **120 items** | CI, 2 extra figures |
| C (stretch) | 150/locale | +M2b | 20–25 pages | 200 items | second dataset, significance tests, web demo |

---

## 11. Deliverables and Acceptance Criteria

| # | Deliverable | Acceptance |
|---|---|---|
| D1 | Java repository | `mvn package` succeeds; one command reproduces the full matrix |
| D2 | Rewrite system | M0–M3 selectable by config/CLI |
| D3 | Evaluation harness | All metrics in §9.2 computed with CIs |
| D4 | Report | 15–20 pages; one section per RQ; 6–8 figures; 8–10 tables |
| D5 | Demo | 3 cases: typo, code-switch, ambiguous short |

**Definition of done:**

- [ ] 16/16 experiment cells complete
- [ ] All three RQs answered with numbers (including negative results)
- [ ] Human agreement reported
- [ ] Offline reproduction verified
- [ ] Demo rehearsed under 5 minutes

---

## 12. Milestones

Relative days; calibrate to the actual deadline.

| Phase | Work | Exit criterion |
|---|---|---|
| P1 (2–3 days) | Skeleton, data loader, indexes, M0 baseline, metric skeleton | M0 numbers reproduced; data report generated |
| P2 (3–4 days) | Decision client, M1–M3 rewriters, gate | Each variant runs; structured output validated |
| P3 (2–3 days) | Full matrix, CIs, human check | 16 cells populated; κ reported |
| P4 (2 days) | Report, figures, error taxonomy | Draft report complete |
| P5 (1 day) | Demo, rehearsal | 5-minute demo passes |

---

## 13. Risks and Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| ESCI download restricted | Blocked start | Mirror / `small_version` / official KDD Cup repo |
| No usable LLM key | Rewrites unavailable | Cached snapshots + mock backend; swap key later |
| Decision-model API unavailable | No real decision calls | Protocol-compatible LLM backend; interface unchanged |
| E labels are sparse | Unstable metrics | Bootstrap CIs; report denominators; sensitivity analysis |
| ESCI locales are not truly "low-resource" | RQ2 wording invalid | Reframe as cross-lingual/code-switching degradation; measure vocabulary coverage as the resource proxy |
| Time shortage | Incomplete delivery | Drop to Tier A: keep RQ3, cut code-switching group |

---

## 14. Non-Goals

- Multi-turn dialogue, cart, checkout, after-sales
- User profiles or long-term memory
- Model fine-tuning
- Production UI, authentication, database
- Free-form ReAct agent
- Full-scale ESCI training/evaluation

---

## 15. Open Decisions

| # | Decision | Owner | Status |
|---|---|---|---|
| O1 | Confirm Tier B | User | Pending |
| O2 | Deadline / presentation format | User | Pending |
| O3 | Report language (Chinese vs English) | User | Pending |
| O4 | LLM provider and key availability | User | Pending |
| O5 | Code-switching construction rules | Team | Pending |

---

## 16. Glossary

| Term | Meaning |
|---|---|
| ESCI | Exact / Substitute / Complement / Irrelevant relevance labels |
| RRF | Reciprocal Rank Fusion |
| CPR | Constraint Preservation Rate |
| Gate | Post-rewrite validation that can reject a rewrite |
| Fallback | Reverting to the original query when the gate fails |
| Code-switching | Mixing two languages inside one query |
