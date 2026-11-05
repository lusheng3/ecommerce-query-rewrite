# ESCI Query Rewrite — Experiment Report

Generated: 2026-11-05T13:50:36.258966800Z

Backend: **offline-heuristic** · Variants: 370

> **Honesty note.** If the backend is `offline-heuristic`, the rewrite and routing
> decisions were produced by a deterministic rule engine, not by an LLM. The
> pipeline, gate, retrieval, and metrics are the real deliverable; the numbers
> must not be presented as LLM results. Add an API key and rerun the same command
> to obtain model results with an unchanged protocol.

## 0. What was run

| Item | Value |
|---|---|
| Methods | M0 original, M1 free rewrite, M2 router+structured+gate, M3 + catalog RAG |
| Groups | us 100, es 100, jp 100, code_switch 70 |
| Retrieval | BM25 + hashed char-ngram dense + RRF(k=60), numeric hard filters, top-10 |
| Labels | E=3, S=2, C=1, I=0; unjudged distractors treated as I |
| Backend | offline-heuristic |

Construction warnings:

- jp: only 91/100 variants available before fallback fill

## 1. Retrieval utility by method and group

Mean Recall/NDCG with 95% bootstrap intervals. `ΔRecallE` resamples the
per-query paired difference against M0. Intervals describe the sampled queries;
they are not a significance test against a hypothetical population.

| Method | Group | n | Recall@10 | RecallE@10 [CI] | NDCG@10 | MRR | ΔRecallE [CI] |
|---|---|---:|---:|---|---:|---:|---|
| M0 | us | 100 | 0.417 | 0.513 [0.454, 0.577] | 0.634 | 0.666 | +0.000 [+0.000, +0.000] |
| M0 | es | 100 | 0.368 | 0.461 [0.398, 0.524] | 0.617 | 0.696 | +0.000 [+0.000, +0.000] |
| M0 | jp | 100 | 0.294 | 0.424 [0.360, 0.490] | 0.601 | 0.691 | +0.000 [+0.000, +0.000] |
| M0 | code_switch | 70 | 0.411 | 0.478 [0.415, 0.549] | 0.640 | 0.698 | +0.000 [+0.000, +0.000] |
| M1 | us | 100 | 0.416 | 0.517 [0.450, 0.577] | 0.633 | 0.662 | +0.004 [-0.009, +0.015] |
| M1 | es | 100 | 0.369 | 0.462 [0.406, 0.522] | 0.619 | 0.702 | +0.001 [-0.012, +0.014] |
| M1 | jp | 100 | 0.298 | 0.429 [0.363, 0.494] | 0.609 | 0.709 | +0.005 [+0.000, +0.011] |
| M1 | code_switch | 70 | 0.341 | 0.394 [0.325, 0.463] | 0.554 | 0.636 | -0.083 [-0.129, -0.044] |
| M2 | us | 100 | 0.414 | 0.508 [0.447, 0.570] | 0.633 | 0.664 | -0.005 [-0.020, +0.009] |
| M2 | es | 100 | 0.357 | 0.449 [0.391, 0.509] | 0.596 | 0.689 | -0.012 [-0.025, -0.001] |
| M2 | jp | 100 | 0.291 | 0.419 [0.354, 0.486] | 0.595 | 0.683 | -0.005 [-0.013, +0.000] |
| M2 | code_switch | 70 | 0.348 | 0.405 [0.337, 0.475] | 0.561 | 0.607 | -0.073 [-0.121, -0.034] |
| M3 | us | 100 | 0.417 | 0.503 [0.441, 0.569] | 0.640 | 0.678 | -0.010 [-0.042, +0.020] |
| M3 | es | 100 | 0.363 | 0.457 [0.398, 0.517] | 0.614 | 0.709 | -0.005 [-0.023, +0.015] |
| M3 | jp | 100 | 0.291 | 0.419 [0.357, 0.489] | 0.595 | 0.683 | -0.005 [-0.013, +0.000] |
| M3 | code_switch | 70 | 0.384 | 0.450 [0.381, 0.525] | 0.613 | 0.664 | -0.028 [-0.061, +0.001] |

### 1.1 RecallE@10 by defect type

The aggregate hides the ablation's intended mechanism. This table keeps the
defect classes separate.

| Group | Defect | n | M0 | M1 | M2 | M3 |
|---|---|---:|---:|---:|---:|---:|
| us | clean | 25 | 0.452 | 0.465 | 0.452 | 0.452 |
| us | short | 25 | 0.540 | 0.533 | 0.530 | 0.530 |
| us | constrained | 25 | 0.457 | 0.468 | 0.448 | 0.467 |
| us | typo | 25 | 0.602 | 0.601 | 0.602 | 0.562 |
| es | clean | 25 | 0.544 | 0.559 | 0.544 | 0.544 |
| es | short | 25 | 0.587 | 0.585 | 0.573 | 0.567 |
| es | constrained | 25 | 0.256 | 0.265 | 0.234 | 0.242 |
| es | typo | 25 | 0.458 | 0.438 | 0.446 | 0.474 |
| jp | clean | 34 | 0.398 | 0.412 | 0.398 | 0.398 |
| jp | short | 25 | 0.425 | 0.423 | 0.428 | 0.428 |
| jp | constrained | 16 | 0.517 | 0.522 | 0.480 | 0.480 |
| jp | typo | 25 | 0.398 | 0.397 | 0.398 | 0.398 |
| code_switch | code_switch | 70 | 0.478 | 0.394 | 0.405 | 0.450 |

## 2. Fidelity and gate behavior

| Method | Group | CPR | Entailment | Fallback rate | Accept rate | Clarification |
|---|---|---:|---:|---:|---:|---:|
| M0 | us | 1.000 | 1.000 | 0.0% | 100.0% | 0.0% |
| M0 | es | 1.000 | 1.000 | 0.0% | 100.0% | 0.0% |
| M0 | jp | 1.000 | 1.000 | 0.0% | 100.0% | 0.0% |
| M0 | code_switch | 1.000 | 1.000 | 0.0% | 100.0% | 0.0% |
| M1 | us | 1.000 | 1.000 | 0.0% | 100.0% | 0.0% |
| M1 | es | 1.000 | 1.000 | 0.0% | 100.0% | 0.0% |
| M1 | jp | 0.997 | 1.000 | 0.0% | 100.0% | 0.0% |
| M1 | code_switch | 1.000 | 1.000 | 0.0% | 100.0% | 0.0% |
| M2 | us | 1.000 | 0.980 | 0.0% | 100.0% | 0.0% |
| M2 | es | 1.000 | 0.951 | 0.0% | 100.0% | 0.0% |
| M2 | jp | 0.997 | 0.965 | 1.0% | 99.0% | 0.0% |
| M2 | code_switch | 1.000 | 0.629 | 1.4% | 98.6% | 0.0% |
| M3 | us | 1.000 | 0.903 | 0.0% | 100.0% | 0.0% |
| M3 | es | 1.000 | 0.840 | 2.0% | 98.0% | 1.0% |
| M3 | jp | 0.997 | 0.960 | 1.0% | 99.0% | 0.0% |
| M3 | code_switch | 1.000 | 0.619 | 2.9% | 97.1% | 0.0% |

### 2.1 Gate decisions by defect type (M3)

| Defect | n | CPR | Fallback | L0 | L1 | L2 | L3 | L4 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| clean | 84 | 1.000 | 0.0% | 84 | 0 | 0 | 0 | 0 |
| short | 75 | 1.000 | 1.3% | 74 | 0 | 0 | 0 | 1 |
| constrained | 66 | 0.995 | 3.0% | 64 | 1 | 1 | 0 | 0 |
| typo | 75 | 1.000 | 0.0% | 75 | 0 | 0 | 0 | 0 |
| code_switch | 70 | 1.000 | 2.9% | 68 | 0 | 2 | 0 | 0 |

## 3. Fine-grained ESCI attribution

`E→S dilution` counts rank slots that held an Exact product under M0 and a
Substitute under the method, divided by the number of Exact slots under M0.
Win/Tie/Loss compares per-query RecallE@10 against M0.

| Method | Group | E→S dilution | Win | Tie | Loss | NDCG up / RecallE down |
|---|---|---:|---:|---:|---:|---:|
| M1 | us | 0.040 | 8 | 88 | 4 | 0 |
| M1 | es | 0.042 | 5 | 90 | 5 | 1 |
| M1 | jp | 0.032 | 4 | 94 | 2 | 0 |
| M1 | code_switch | 0.092 | 6 | 40 | 24 | 0 |
| M2 | us | 0.045 | 6 | 86 | 8 | 0 |
| M2 | es | 0.042 | 5 | 84 | 11 | 0 |
| M2 | jp | 0.032 | 2 | 92 | 6 | 2 |
| M2 | code_switch | 0.106 | 9 | 39 | 22 | 0 |
| M3 | us | 0.051 | 10 | 79 | 11 | 0 |
| M3 | es | 0.069 | 14 | 73 | 13 | 0 |
| M3 | jp | 0.032 | 2 | 92 | 6 | 2 |
| M3 | code_switch | 0.110 | 7 | 49 | 14 | 0 |

### 3.1 Rank-slot label transitions, M0 → M3 (all groups)

Rows: M0 label at rank slot i. Columns: M3 label at the same slot.

| From \ To | E | S | C | I |
|---|---:|---:|---:|---:|
| E | 1183 | 90 | 23 | 143 |
| S | 91 | 510 | 2 | 75 |
| C | 23 | 5 | 158 | 19 |
| I | 120 | 77 | 10 | 1171 |

### 3.2 Worked examples (M3, first rewritten row per defect)

| Group | Defect | Original | Rewrite | Level | CPR | RecallE M0 → M3 |
|---|---|---|---|---|---:|---|
| es | short | utensilios ecologicos | utensilios ecologico | L0 | 1.000 | 0.308 → 0.231 |
| es | constrained | 4 pin conector led sin soldadura | 4 pin conector led | L0 | 1.000 | 0.310 → 0.345 |
| es | typo | oro cadena hombue | oro cadena hombre | L0 | 1.000 | 0.214 → 0.286 |
| code_switch | code_switch | galaxy s8 plus battery ケース with screen cover | galaxy s8 plus battery case with screen cover | L0 | 1.000 | 1.000 → 1.000 |

## 4. Multilingual degradation

Catalog vocabulary coverage is the resource proxy. `r` is the Pearson
correlation between coverage and per-query ΔRecallE against M0.

| Group | Coverage | ΔRecallE (M3) | r(coverage, ΔRecallE) | n |
|---|---:|---:|---:|---:|
| us | 0.885 | -0.010 | +0.001 | 100 |
| es | 0.870 | -0.005 | +0.074 | 100 |
| jp | 0.871 | -0.005 | -0.095 | 100 |
| code_switch | 0.828 | -0.028 | -0.100 | 70 |

## 5. Answers to the research questions

### RQ1 — Is fidelity measurable, and how does it trade off with utility?

On `us`: M0 RecallE@10 = 0.513; M1 = 0.517 (CPR 1.000); M2 = 0.508 (CPR 1.000); M3 = 0.503 (CPR 1.000). The paired ΔRecallE for M3 is -0.010, so RAG-grounded structured rewriting did not improve RecallE@10. Fidelity is mechanically measurable and stays high for structured methods. The observed E→S dilution for M3 is 0.051, which localizes where graded relevance and exact-product recall disagree.

In this run the offline free rewrite copies every source token, so its CPR (1.000) does not separate it from the structured methods. That is a property of the deterministic fallback, not evidence that an unconstrained LLM would be safe: with a real model, M1 is the condition where constraint drift is expected.

The gate fallback rates reported above are the operational cost of the fidelity
guarantee: every fallback is a rewrite the system refused to trust. The rates
are low in this run because the offline router keeps most queries unchanged;
section 2.1 shows exactly which defect classes triggered a fallback. A real
model that rewrites more aggressively would move work into the ladder without
changing the protocol.

Negations are enforced as a **gate check**, not as a retrieval filter: product
text does not reliably encode absence, so filtering on the negated noun removes
relevant products. Numeric constraints are the only hard pre-filter. This is
stated here because it bounds how much the retrieval layer can enforce.

### RQ2 — How does rewriting degrade across languages and code-switching?

Code-switch RecallE@10: M0 0.478, M1 0.394, M2 0.405, M3 0.450. Catalog RAG narrows the loss relative to M2. Japanese and Spanish are not low-resource languages in ESCI; the defensible claim is **cross-lingual and code-switching degradation under a monolingual catalog**, with catalog vocabulary coverage as the resource proxy. The correlation table in section 4 must be read together with its sample size; a near-zero r is a real result, not a failed experiment.

### RQ3 — Does ESCI give finer attribution than NDCG?

Across all groups, M3 has 2 NDCG-up/RecallE-down queries out of 370 (0.5%). The E→S dilution table in section 3 localizes label movement even when NDCG moves in the same direction as RecallE. When the counterexample count is zero, the honest conclusion is that the two metrics agreed on this sample, not that fine-grained attribution is unnecessary; the transition matrix still shows which grades replaced which.

## 6. Limitations (must be stated in the presentation)

1. **Backend**: offline-heuristic. If offline, no LLM was called.
2. **Synthetic defects**: typos and code-switching are constructed; judgments are reused.
3. **Distractors**: catalog-only products are treated as Irrelevant without human judgment.
4. **Dense retrieval**: hashed character n-grams, not a neural embedding model.
5. **Labels**: ESCI labels are query-product relevance, not purchase outcomes.
6. **Human fidelity check**: 120 sampled rewrites must be annotated before claiming CPR validity.
7. **Offline router**: the deterministic backend keeps unchanged queries, so the
   gate fires rarely and M2/M3 can look like M0. This is not evidence that a
   real LLM router would be safe; it is evidence that the protocol is inert
   when the generator is conservative.
8. **Negation scope**: negations are checked for fidelity but not applied as
   retrieval filters; absence is not reliably encoded in product text.

## 7. Threats to validity

- **Construct validity**: CPR only sees constraints the extractor knows.
  Colors, genders, attributes, and numbers are covered; brands, materials,
  and implied constraints are not. The human sheet is the check for that gap.
- **Internal validity**: typo and code-switch variants are synthetic, and the
  offline router is conservative. Both reduce the observed treatment effect.
- **External validity**: the catalog is a 5,000-distractor sample, not the full
  ESCI catalog; recall levels are therefore sample-specific.
- **Conclusion validity**: bootstrap intervals cover the sampled queries, not
  the population of all shoppers. Report them as uncertainty, not significance.
- **Metric validity**: ESCI labels are relevance judgments made for the original
  query. Reusing them for a synthetic typo or code-switch variant assumes the
  intent is unchanged; that assumption is explicit, not proven.

## 8. Reproduce

```bash
mvn -q -DskipTests package
java -jar target/esci-query-rewrite-0.1.0-SNAPSHOT.jar run-experiment \
  --examples data/raw/shopping_queries_dataset_examples.jsonl \
  --products data/raw/shopping_queries_dataset_products.jsonl \
  --out reports
```
