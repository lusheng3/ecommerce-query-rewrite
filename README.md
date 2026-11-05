# ESCI Query Rewrite Lab

Course assignment 04 — **E-commerce Query Rewriting and Intent Disambiguation**.

A search-side query rewriting module that decides *whether* and *how* to rewrite a query,
grounds the rewrite in the real product catalog, and evaluates it with a
fidelity/utility framework that is finer-grained than NDCG.

> Not a shopping agent, not a chatbot, not a recommender. One query in, a better-ranked
> result list out, with evidence about what the rewrite preserved and what it changed.

See [`PRD.md`](PRD.md) (English) and [`docs/PRD.zh-CN.md`](docs/PRD.zh-CN.md) (Chinese) for the specification.
The generated experiment report is [`reports/REPORT.md`](reports/REPORT.md).

## Status

Implemented end to end:

- ESCI Arrow-stream sampler with distractors (`tools/build_dataset.py`)
- Locale-aware BM25 (Lucene analyzers for `us`, `es`, `jp`)
- Offline hashed char-n-gram dense index + RRF(k=60) hybrid retrieval
- M0–M3 ablation, structured rewrite schema, five-check gate with L0–L4 ladder
- Fidelity (CPR, entailment) and utility (Recall, RecallE, NDCG, MRR) metrics
- ESCI fine-grained attribution: ΔRecallE, E→S dilution, rank-slot transitions, Win/Tie/Loss
- 120-item human fidelity sheet + Cohen's κ command
- Reproducible report and CSV outputs

The default backend is a deterministic offline rule engine. If an LLM API key is
present, the same protocol runs against a remote model; the report labels which
backend produced the numbers.

## Requirements

- Java 21
- Maven 3.9+
- Python 3.10+ with `pyarrow` (only to build the sample)

## Quick start

```bash
# 1. Build the runnable jar
mvn -q -DskipTests package

# 2. Verify retrieval dependencies without a dataset
java -jar target/esci-query-rewrite-0.1.0-SNAPSHOT.jar smoke

# 3. Build the ESCI sample (download the Arrow files first, see below)
python tools/build_dataset.py \
  --arrow-dir data/raw/arrow --out-dir data/raw \
  --per-locale 140 --seed 42 --distractors 5000

# 4. Audit the sample
java -jar target/esci-query-rewrite-0.1.0-SNAPSHOT.jar health

# 5. Run the full matrix and write reports/
java "-Dstdout.encoding=UTF-8" -jar target/esci-query-rewrite-0.1.0-SNAPSHOT.jar run-experiment --out reports

# 6. Inspect one query end to end
java "-Dstdout.encoding=UTF-8" -jar target/esci-query-rewrite-0.1.0-SNAPSHOT.jar inspect-query \
  --query "waterproof jacket" --locale us --defect typo
```

On Windows, quote `"-Dstdout.encoding=UTF-8"` as shown; otherwise Java parses
`.encoding` as the main class.

## Dataset

Amazon ESCI (KDD Cup 2023), locales `us`, `es`, `jp`, labels E / S / C / I.

The public Hugging Face mirror stores the joined query-product table as **Arrow IPC
stream** files, not Arrow file format. Download them to `data/raw/arrow/`:

```
data/raw/arrow/en-0.arrow  en-1.arrow  en-2.arrow
data/raw/arrow/es.arrow
data/raw/arrow/jp.arrow
```

```bash
curl -L -o data/raw/arrow/jp.arrow \
  https://hf-mirror.com/datasets/henilp105/ESCI/resolve/main/jp/data-00000-of-00001.arrow
# ...same pattern for es and en-0/1/2
```

`tools/build_dataset.py` reads streams with `pyarrow.ipc.open_stream`, keeps
`small_version == 1`, samples 140 queries per locale with a fixed seed, emits every
judged product, and adds 5,000 catalog-only distractor products per locale.

Outputs (git-ignored):

```
data/raw/shopping_queries_dataset_examples.jsonl
data/raw/shopping_queries_dataset_products.jsonl
data/raw/sample_manifest.json
```

## Commands

| Command | Purpose |
|---|---|
| `health` | Audit label distribution, judgment counts, script mixing, catalog language |
| `build-variants` | Build and dump the stratified variant set (100/locale + 70 code-switch) |
| `run-experiment` | Run M0–M3 across `us`, `es`, `jp`, `code_switch` and write reports |
| `inspect-query` | Show rewrite, gate level, and top-10 for one query |
| `kappa` | Cohen's κ from two annotation columns (`--file annotated.csv`) |
| `smoke` | Check Lucene BM25 and locale analyzers (no dataset) |
| `version` | Print version |

Options: `--examples`, `--products`, `--out`, `--seed`, `--limit`, `--groups`.

Environment:

| Variable | Effect |
|---|---|
| `DASHSCOPE_API_KEY` / `OPENAI_API_KEY` / `LLM_API_KEY` | Enable the remote chat backend |
| `LLM_BASE_URL` | OpenAI-compatible endpoint (default DashScope compatible mode) |
| `LLM_MODEL` | Model name (default `qwen-plus`) |
| `JEV_API_KEY`, `JEV_BASE_URL` | Optional TypeSafe/Jev decision endpoint |
| `ESCI_EXAMPLES`, `ESCI_PRODUCTS`, `ESCI_REPORTS` | Path overrides |

No key means `offline-heuristic`: deterministic routing and rewriting, no network,
no fabricated LLM numbers.

## Design in one picture

```
query
  → intent / ambiguity routing      (keep, rewrite, or ask for clarification)
  → RAG pre-retrieval               (real catalog vocabulary + typo correction)
  → structured rewrite              (core / hard constraints / negations / expansion / sub-intents)
  → gate                            (schema, constraints, entailment, confidence, retrieval sanity)
  → hybrid retrieval                (BM25 + dense + RRF k=60, numeric hard filters)
  → evaluation                      (fidelity + ESCI fine-grained utility)
```

Method variants for the ablation:

| Variant | Router | RAG | Rewrite | Gate |
|---|---|---|---|---|
| M0 | ✗ | ✗ | none | ✗ |
| M1 | ✗ | ✗ | free rewrite | ✗ |
| M2 | ✓ | ✗ | structured | ✓ |
| M3 | ✓ | ✓ | structured | ✓ |

Gate ladder: `L0` accept → `L1` rewrite with original constraints → `L2` dual-query
RRF → `L3` original query only → `L4` clarification.

Two decisions worth knowing when reading the report:

- **Negations are a gate check, not a retrieval filter.** Catalog product text does
  not encode absence reliably, so dropping documents by the negated noun removes
  relevant products. Only numeric constraints are hard pre-filters.
- **Dense retrieval is hashed character n-grams with TF-IDF cosine**, not a neural
  embedding. It captures sub-word overlap (useful for typos and Japanese) but not
  synonymy.

## Results snapshot (`offline-heuristic`, seed 42)

370 variants: 100 `us`, 100 `es`, 100 `jp`, 70 code-switch. Top-10, RRF k=60.

| Method | us RecallE | es RecallE | jp RecallE | code-switch RecallE |
|---|---:|---:|---:|---:|
| M0 original | 0.513 | 0.461 | 0.424 | 0.478 |
| M1 free rewrite | 0.517 | 0.462 | 0.429 | 0.394 |
| M2 structured + gate | 0.508 | 0.449 | 0.419 | 0.405 |
| M3 + catalog RAG | 0.503 | 0.457 | 0.419 | 0.450 |

Honest reading: with the deterministic backend, rewrites are conservative and
utility is close to M0. RAG narrows the code-switch loss (0.405 → 0.450) but does
not beat the original query. Structured methods keep CPR near 1.0; the offline free
rewrite also copies all tokens, so this run does not demonstrate free-rewrite drift.
The full report includes per-defect breakdowns, confidence intervals, E→S dilution,
and rank-slot transitions.

## Layout

```
src/main/java/com/esci/rewrite/
  Main.java              CLI entry point
  config/                paths and runtime settings
  model/                 product, query, judgment, label, variant records
  data/                  ESCI loader and data health audit
  index/                 locale analyzers, BM25, dense, hybrid retriever
  llm/                   decision protocol, offline engine, remote + Jev clients
  rewrite/               M0–M3, structured schema, catalog vocabulary, constraints
  gate/                  five checks and fallback ladder
  eval/                  metrics, bootstrap, experiment runner
  experiment/            variant construction
  report/                Markdown/CSV writer and human-check sheet
src/test/java/           metrics, gate, vocabulary, constraint tests
tools/build_dataset.py   Arrow-stream sampler
docs/                    Chinese PRD, annotation guide, experiment protocol
reports/                 generated outputs (git-ignored except the report)
```

## Human fidelity check

`run-experiment` writes `reports/human_check.csv` with 120 items (40 each from M1,
M2, M3). Two annotators fill `label_a` and `label_b` with `1` (intent and constraints
preserved) or `0` (drift), then:

```bash
java -jar target/esci-query-rewrite-0.1.0-SNAPSHOT.jar kappa --file reports/human_check.csv
```

See [`docs/annotation-guide.md`](docs/annotation-guide.md). The CSV ships
**unannotated**; the report states this and does not claim human-validated CPR.

## Non-goals

Multi-turn dialogue, cart/checkout, user profiles, model fine-tuning, production UI,
free-form ReAct agents, databases.
