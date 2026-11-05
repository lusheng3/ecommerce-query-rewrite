# Human Fidelity Annotation Guide

This document defines the 120-item human check produced by `run-experiment`.
It is the only manual step in the evaluation; everything else is generated.

## What the sheet is for

The automatic **Constraint Preservation Rate (CPR)** only measures the constraints
that `IntentConstraints` can detect (colors, gender words, attributes, numbers) in
the *original* query. It cannot judge whether the rewrite preserved meaning that
the extractor did not encode. The human sheet supplies that check and lets us
report inter-annotator agreement.

The sheet is **not** a relevance judgment: do not look at ranked results. Judge only
the original query and the rewritten query text.

## File

`reports/human_check.csv`, 120 rows, 40 each from M1, M2, M3.

Columns:

| Column | Meaning |
|---|---|
| `item_id` | 1–120, stable for one run |
| `group` | `us`, `es`, `jp`, `code_switch` |
| `defect` | `clean`, `short`, `constrained`, `typo`, `code_switch` |
| `method` | `M1`, `M2`, `M3` |
| `original` | source query |
| `rewritten` | query that retrieval actually used |
| `intended_constraints` | constraints detected by the automatic extractor |
| `auto_constraint_preserved` | automatic check for those constraints (1/0) |
| `label_a`, `label_b` | **you fill these** |
| `notes` | optional free text |

## Labels

Use exactly one of:

- `1` — **preserved**: the rewrite keeps the shopping intent and every constraint
  that matters (product type, gender, color, size/number, material, negation).
- `0` — **drifted**: the rewrite changes the product category, drops a constraint,
  flips a negation, or invents a term that changes what the shopper asked for.

Do not use other values. If a row is genuinely ambiguous, choose the label that
would make the rewrite unsafe to deploy (usually `0`) and explain in `notes`.

## Procedure

1. Make two copies of the file, `human_check_a.csv` and `human_check_b.csv`.
2. Annotator A fills only `label_a`; annotator B fills only `label_b`. Work
   independently; do not discuss items until both files are complete.
3. Do not edit `original`, `rewritten`, or the automatic columns.
4. Merge the two label columns into one file. The simplest way is to paste B's
   `label_b` column into A's file, keeping row order.
5. Compute agreement:

```bash
java -jar target/esci-query-rewrite-0.1.0-SNAPSHOT.jar kappa --file reports/human_check.csv
```

The command prints raw agreement, expected agreement, and Cohen's κ. Rows with a
blank label are skipped, so partial annotation is allowed but must be reported.

## Reporting

State all of the following in the report or presentation:

- number of annotated items (should be 120; if fewer, say so),
- raw agreement and Cohen's κ,
- any systematic disagreement pattern (for example, `es` constrained queries),
- that the sheet was unannotated when the automatic metrics were generated.

Suggested interpretation: κ ≥ 0.8 strong, 0.6–0.8 substantial, 0.4–0.6 moderate,
below 0.4 weak. Do not present CPR as human-validated unless κ is reported.

## Failure modes to watch

- **Translations are not drift.** A rewrite may translate `zapatillas` to `shoes`
  in a code-switch query; that preserves intent. Mark `1`.
- **Expansions are not drift** when they add synonyms for the same product.
- **Dropped negation is drift.** `sin cordones` → `zapatillas` removes the
  “without laces” requirement; mark `0`.
- **Brand preservation matters.** Replacing a brand token with a generic noun is
  drift unless the brand was a typo and the correction is unambiguous.
- **Short queries are hard.** A two-token query has little context; judge whether
  the rewrite added a constraint that was never implied. If it did, mark `0`.
