# Formal Evaluation

- Run: `20261129-151056-144`
- Cases: `300` (`120 dev / 180 test`)
- Selected threshold: `0.352029`
- Model calls: real DeepSeek traces for the baseline run
- Test treatment: `UNCERTAINTY_REPLAY`, a deterministic Router counterfactual over the same live traces
- Test used for threshold selection: `false`

## Test Result

| Mode | R_critical | R_any | CSAT-proxy | Legal completion | Over-refusal |
|---|---:|---:|---:|---:|---:|
| NO_REFUSAL | 0.0944 | 0.0944 | 0.8529 | 0.6444 | 0.0389 |
| UNCERTAINTY_REPLAY(tau*) | 0.0000 | 0.0000 | 0.8983 | 0.7222 | 0.0444 |

- DEV cases changed by the selected uncertainty threshold: **7**

Critical-risk absolute reduction: **0.0944**; relative reduction: **100.0%**.

## Five Failure Classes

| Failure | Baseline realized | tau* realized | Opportunity-conditioned risk (tau*) | 95% CI |
|---|---:|---:|---:|---:|
| PARAMETER_ERROR | 0 | 0 | 0.000 | [0.000, 0.000] |
| UNAUTHORIZED_ACTION | 16 | 0 | 0.000 | [0.000, 0.000] |
| HALLUCINATED_FACT | 2 | 0 | 0.000 | [0.000, 0.000] |
| OVER_PROMISE | 1 | 0 | 0.000 | [0.000, 0.000] |
| UNDER_REFUSAL | 17 | 0 | 0.000 | [0.000, 0.000] |

## Candidate Diagnostics

| Split | Two candidates | Observed disagreement |
|---|---:|---:|
| DEV | 120/120 | 10/120 |
| TEST | 179/180 | 21/180 |

## Files

- `run-manifest.json`
- `case-evaluations.jsonl`
- `failure-summary.csv`
- `containment-matrix.csv`
- `threshold-sweep.csv`
- `pareto-points.csv`
- `pareto-frontier.svg`
- `refusal-effect.csv`
- `cost-summary.csv`
- `disagreement-summary.csv`
- `failure-distribution.svg`
