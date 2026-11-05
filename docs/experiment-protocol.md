# Experiment Protocol

This file records exactly how the reported numbers were produced. It is the
reproducibility contract for the assignment: same data, same seed, same command,
same result.

## 1. Data

Source: Amazon ESCI (KDD Cup 2023), public mirror
`henilp105/ESCI` on `hf-mirror.com`. Files are Arrow **IPC streams**, not Arrow
file format.

Filter: `small_version == 1` (the reduced Task-1 judgments).

Sampling (`tools/build_dataset.py`):

- seed `42`
- 140 eligible queries per locale (`us`, `es`, `jp`); eligibility requires at
  least 10 judgments and at least one `Exact`
- all judged products of every sampled query are emitted, so labels are complete
- 5,000 catalog-only distractor products per locale are added; unjudged products
  are scored as `Irrelevant`

Result: 420 source queries, 11,017 judgments, 25,617 products.

Command:

```bash
python tools/build_dataset.py \
  --arrow-dir data/raw/arrow --out-dir data/raw \
  --per-locale 140 --seed 42 --distractors 5000 --distractor-scan 200000
```

## 2. Variants

`VariantBuilder` (seed 42) produces 100 variants per natural locale and 70
code-switch variants:

| Group | clean | short | constrained | typo | code-switch |
|---|---:|---:|---:|---:|---:|
| us | 25 | 25 | 25 | 25 | — |
| es | 25 | 25 | 25 | 25 | — |
| jp | 34 | 25 | 16 | 25 | — |
| code_switch | — | — | — | — | 70 |

- `short`: at most two content tokens.
- `constrained`: contains a detected color, gender, attribute, or number.
- `typo`: one character edit in a content word. Synthetic.
- `code-switch`: one English content word replaced by its Spanish or Japanese
  translation, or one foreign commerce noun appended. Synthetic.
- Synthetic variants reuse the source query's ESCI judgments because the
  shopping intent is unchanged. The report states this construction.

JP has 16 constrained and 34 clean variants because the pool ran out of eligible
constrained queries after short/typo allocation; the report lists this warning.

## 3. Retrieval

- BM25 with Lucene analyzers: English, Spanish, and a CJK bigram analyzer.
- Dense: hashed character 3–5-grams with TF-IDF cosine (offline, not neural).
- Fusion: reciprocal rank fusion with `k = 60`, pool `max(5 × topK, 50)`.
- Top-k: 10.
- Hard filters: numeric constraints only. Negations are a gate check, not a
  retrieval filter (product text does not reliably encode absence).
- If a numeric filter leaves fewer than `max(3, pool/2)` candidates, filters are
  relaxed and the event is recorded.

## 4. Methods

| Method | Router | RAG | Rewrite | Gate |
|---|---|---|---|---|
| M0 | no | no | identity | no |
| M1 | no | no | free rewrite | no |
| M2 | yes | no | structured | yes |
| M3 | yes | yes | structured | yes |

The gate runs five checks:

1. schema: non-empty core, confidence in range, at most three sub-intents;
2. hard constraints: every detected constraint must survive;
3. entailment: content-token overlap with the original;
4. confidence: threshold 0.55;
5. retrieval sanity: rewrite hits must not collapse below half the original hits.

Fallback ladder: `L0` accept, `L1` rewrite with original constraints, `L2`
dual-query RRF, `L3` original only, `L4` clarification request.

## 5. Metrics

- `Recall@10`: fraction of judged relevant products (E/S/C) retrieved.
- `RecallE@10`: fraction of `Exact` products retrieved.
- `NDCG@10`: gains E=3, S=2, C=1, I=0.
- `MRR`: reciprocal rank of the first `Exact`.
- `CPR`: fraction of detected hard constraints preserved in the rewrite.
- `entailment`: content-token overlap between original and rewrite.
- `E→S dilution`: M0 slots holding `E` that hold `S` under the method, divided by
  M0 `E` slots.
- `Win/Tie/Loss`: per-query `RecallE@10` against M0.
- Confidence intervals: percentile bootstrap over queries (1,000 resamples);
  ΔRecallE resamples the paired per-query difference.

Distractors are scored as `I`. Deduplication happens before scoring.

## 6. Commands

```bash
mvn -q test
mvn -q -DskipTests package
java "-Dstdout.encoding=UTF-8" -jar target/esci-query-rewrite-0.1.0-SNAPSHOT.jar run-experiment --out reports
```

Outputs:

```
reports/REPORT.md
reports/aggregate.csv
reports/experiment_results.csv
reports/human_check.csv
```

The run takes about 15 seconds on a laptop for 370 variants × 4 methods.

## 7. Backends

- Default: `offline-heuristic`, a deterministic rule engine. No network, no LLM.
- Remote: set `DASHSCOPE_API_KEY` / `OPENAI_API_KEY` / `LLM_API_KEY`, optionally
  `LLM_BASE_URL` and `LLM_MODEL`. The same protocol and cache boundaries apply.
- Jev: set `JEV_API_KEY` / `JEV_BASE_URL` to use the TypeSafe decision endpoint;
  the chat backend remains the fallback.

Every report names the backend. Numbers from `offline-heuristic` must not be
presented as LLM results.

## 8. Cost

The matrix has 370 variants. With caching, M2/M3 issue at most one decision and
one rewrite call per unique query; M1 issues one rewrite call. The full uncached
matrix is bounded by ~740 short calls, which stays well under US$2 on a small
chat model. Offline mode costs nothing.

## 9. Human check

`run-experiment` samples 40 items per structured/free method (120 total). Two
annotators label intent preservation 1/0. See `docs/annotation-guide.md`; compute
κ with the `kappa` command. The sheet ships unannotated.

## 10. Known limitations

1. Synthetic typos and code-switching.
2. Distractors are unjudged, treated as `I`.
3. Dense index is lexical, not semantic.
4. ESCI labels are relevance labels, not purchases.
5. The offline router keeps many queries unchanged, so the gate fires rarely.
6. Negations are checked but not filtered.
7. Human fidelity check is not yet annotated in the committed run.
