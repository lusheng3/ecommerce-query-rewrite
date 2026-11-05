#!/usr/bin/env python3
"""
Build a reproducible ESCI sample for the query-rewrite experiments.

Input : Arrow stream files downloaded from the public ESCI mirror
        (joined query + product rows, one row per judgment).
Output: JSONL files consumed by the Java pipeline.

Sampling policy (Tier B):
  - keep only the reduced Task-1 version (small_version == 1)
  - keep queries with at least --min-judged judgments and one Exact label
  - sample --per-locale queries per locale with a fixed seed
  - emit every judged product of the sampled queries, so labels are complete
  - add --distractors random catalog-only products per locale; the pipeline
    treats them as Irrelevant (declared as an approximation in the report)

Usage:
  python tools/build_dataset.py --arrow-dir data/raw/arrow --out-dir data/raw \
      --per-locale 140 --seed 42
"""

from __future__ import annotations

import argparse
import json
import random
from collections import defaultdict
from pathlib import Path

import pyarrow as pa
import pyarrow.ipc as ipc


LABELS = ("E", "S", "C", "I")
LABEL_MAP = {
    "E": "E", "S": "S", "C": "C", "I": "I",
    "Exact": "E", "Substitute": "S", "Complement": "C", "Irrelevant": "I",
    "exact": "E", "substitute": "S", "complement": "C", "irrelevant": "I",
}


def normalize_label(label) -> str:
    return LABEL_MAP.get(label, "I")


def iter_batches(paths: list[Path], columns: list[str] | None = None):
    """Yield record batches from Arrow IPC *stream* files."""
    for path in paths:
        with pa.OSFile(str(path), "rb") as source:
            with ipc.open_stream(source) as reader:
                for batch in reader:
                    yield batch.select(columns) if columns else batch


def query_stats(groups: dict[str, list[Path]], small_only: bool):
    """Return {locale: {query_id: [n, e, s, c, i]}}."""
    stats: dict[str, dict[int, list[int]]] = {}
    for locale, paths in groups.items():
        locale_stats: dict[int, list[int]] = {}
        for batch in iter_batches(paths, ["query_id", "esci_label", "small_version"]):
            qids = batch.column("query_id").to_pylist()
            labels = batch.column("esci_label").to_pylist()
            smalls = batch.column("small_version").to_pylist()
            for qid, label, is_small in zip(qids, labels, smalls):
                if qid is None:
                    continue
                if small_only and is_small != 1:
                    continue
                row = locale_stats.setdefault(qid, [0, 0, 0, 0, 0])
                row[0] += 1
                idx = LABELS.index(normalize_label(label))
                row[1 + idx] += 1
        stats[locale] = locale_stats
        total = sum(row[0] for row in locale_stats.values())
        eligible = sum(
            1 for row in locale_stats.values()
            if row[0] >= 10 and row[1] >= 1
        )
        print(f"[stats] {locale}: {len(locale_stats)} queries, {total} rows, "
              f"{eligible} eligible (>=10 judged, >=1 exact)")
    return stats


def sample_queries(stats, per_locale: int, seed: int, min_judged: int, min_exact: int):
    eligible = [
        qid for qid, row in stats.items()
        if row[0] >= min_judged and row[1] >= min_exact
    ]
    eligible.sort()
    rng = random.Random(seed)
    if len(eligible) <= per_locale:
        return eligible
    return sorted(rng.sample(eligible, per_locale))


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--arrow-dir", default="data/raw/arrow")
    parser.add_argument("--out-dir", default="data/raw")
    parser.add_argument("--per-locale", type=int, default=140)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--min-judged", type=int, default=10)
    parser.add_argument("--min-exact", type=int, default=1)
    parser.add_argument("--distractors", type=int, default=5000,
                        help="random catalog-only products per locale (label I)")
    parser.add_argument("--distractor-scan", type=int, default=200000,
                        help="rows scanned when sampling distractor products")
    parser.add_argument("--include-large", action="store_true",
                        help="do not filter to the reduced Task-1 version")
    args = parser.parse_args()

    arrow_dir = Path(args.arrow_dir)
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    groups = {
        "us": sorted(arrow_dir.glob("en-*.arrow")),
        "es": sorted(arrow_dir.glob("es.arrow")),
        "jp": sorted(arrow_dir.glob("jp.arrow")),
    }
    for locale, files in groups.items():
        if not files:
            raise SystemExit(f"no arrow files for locale {locale}")

    stats_by_locale = query_stats(groups, small_only=not args.include_large)

    chosen_by_locale = {}
    for locale, stats in stats_by_locale.items():
        chosen = sample_queries(
            stats, args.per_locale, args.seed, args.min_judged, args.min_exact
        )
        chosen_by_locale[locale] = set(chosen)
        print(f"[sample] {locale}: {len(chosen)} queries selected")

    all_examples = []
    all_products: dict[tuple[str, str], dict] = {}
    manifest = {
        "seed": args.seed,
        "per_locale": args.per_locale,
        "min_judged": args.min_judged,
        "min_exact": args.min_exact,
        "small_only": not args.include_large,
        "locales": {},
    }

    product_columns = [
        "query_id", "query", "product_id", "product_locale", "esci_label",
        "product_title", "product_description", "product_brand", "product_color",
    ]

    for locale, paths in groups.items():
        chosen = chosen_by_locale[locale]
        if not chosen:
            print(f"[skip] {locale}: no eligible queries")
            continue

        seen_queries = set()
        row_count = 0
        label_totals = defaultdict(int)
        distractor_rows: list[tuple] = []
        distractor_seen = 0
        reservoir_size = max(args.distractors * 3, 1)
        rng = random.Random(args.seed * 1000 + sum(ord(c) for c in locale))

        for batch in iter_batches(paths, product_columns):
            data = batch.to_pydict()
            for i in range(batch.num_rows):
                query_id = data["query_id"][i]
                if query_id is not None and query_id in chosen:
                    product_locale = data["product_locale"][i] or locale
                    product_id = data["product_id"][i]
                    label = normalize_label(data["esci_label"][i])
                    all_examples.append({
                        "query_id": str(query_id),
                        "query": data["query"][i],
                        "query_locale": product_locale,
                        "product_id": product_id,
                        "esci_label": label,
                        "split": "test",
                    })
                    seen_queries.add(query_id)
                    row_count += 1
                    if label in LABELS:
                        label_totals[label] += 1
                    key = (product_locale, product_id)
                    if key not in all_products:
                        all_products[key] = {
                            "product_id": product_id,
                            "product_locale": product_locale,
                            "product_title": data["product_title"][i] or "",
                            "product_description": data["product_description"][i] or "",
                            "product_brand": data["product_brand"][i] or "",
                            "product_color": data["product_color"][i] or "",
                        }

                if args.distractors > 0 and distractor_seen < args.distractor_scan:
                    row = (
                        data["product_id"][i],
                        data["product_locale"][i] or locale,
                        data["product_title"][i] or "",
                        data["product_description"][i] or "",
                        data["product_brand"][i] or "",
                        data["product_color"][i] or "",
                    )
                    distractor_seen += 1
                    if len(distractor_rows) < reservoir_size:
                        distractor_rows.append(row)
                    else:
                        replace = rng.randrange(distractor_seen)
                        if replace < reservoir_size:
                            distractor_rows[replace] = row

        rng.shuffle(distractor_rows)
        added_distractors = 0
        for product_id, product_locale, title, description, brand, color in distractor_rows:
            key = (product_locale, product_id)
            if key in all_products or not title:
                continue
            all_products[key] = {
                "product_id": product_id,
                "product_locale": product_locale,
                "product_title": title,
                "product_description": description,
                "product_brand": brand,
                "product_color": color,
            }
            added_distractors += 1
            if added_distractors >= args.distractors:
                break

        manifest["locales"][locale] = {
            "queries": len(seen_queries),
            "judgments": row_count,
            "label_totals": dict(label_totals),
            "distractors": added_distractors,
        }
        print(f"[ok] {locale}: {len(seen_queries)} queries, {row_count} judgments, "
              f"labels={dict(label_totals)}, distractors={added_distractors}")

    examples_path = out_dir / "shopping_queries_dataset_examples.jsonl"
    products_path = out_dir / "shopping_queries_dataset_products.jsonl"
    manifest_path = out_dir / "sample_manifest.json"

    with examples_path.open("w", encoding="utf-8") as handle:
        for row in all_examples:
            handle.write(json.dumps(row, ensure_ascii=False) + "\n")

    with products_path.open("w", encoding="utf-8") as handle:
        for row in all_products.values():
            handle.write(json.dumps(row, ensure_ascii=False) + "\n")

    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    print()
    print(f"examples: {examples_path}  ({len(all_examples)} rows)")
    print(f"products: {products_path}  ({len(all_products)} rows)")
    print(f"manifest: {manifest_path}")


if __name__ == "__main__":
    main()
