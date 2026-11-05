# Data Health Report

Generated: 2026-11-05T13:48:57.216763300Z

This report is generated **before** modeling. It exists to check whether the
planned experiments are supported by the data, especially the multilingual claims.

## 1. Query groups

| Locale | Queries | Judgments | E | S | C | I | E% | Avg judged/query | Median judged | Avg tokens | Latin% | CJK% | Digit% |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| es | 140 | 4067 | 1655 | 1270 | 300 | 842 | 40.7% | 29.1 | 37 | 3.5 | 100% | 0% | 22% |
| jp | 140 | 3965 | 1723 | 1387 | 320 | 535 | 43.5% | 28.3 | 20 | 1.9 | 26% | 94% | 14% |
| us | 140 | 2985 | 1355 | 953 | 144 | 533 | 45.4% | 21.3 | 16 | 3.8 | 100% | 0% | 22% |
| **all** | **420** | **11017** | | | | | | | | | | | |

## 2. Catalog

| Catalog locale | Products | Titles with Latin | Titles with CJK | Avg title tokens |
|---|---:|---:|---:|---:|
| es | 8852 | 100% | 0% | 19.2 |
| jp | 8873 | 79% | 97% | 9.0 |
| us | 7892 | 100% | 1% | 17.4 |

## 3. Checks and warnings

- No blocking issues detected.

## 4. How to read this

- **E%** drives the stability of `Recall_E`. If E is sparse, report confidence intervals and denominators.
- **Latin% / CJK%** indicate script mixing. A locale with high CJK% but a Latin-only catalog is a
  **cross-lingual retrieval** setting, not a "low-resource language" setting. The report must say so.
- **Avg judged/query** bounds how many E items a single query can contribute; small pools make
  single-query wins and losses swing the mean.
- Queries are tokenized by whitespace here, so Japanese token counts are understated.
