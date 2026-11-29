# Formal Evaluation

- Run: `20261129-123148-784`
- Cases: `300` (`120 dev / 180 test`)
- Selected threshold: `1.0`
- Model calls: real DeepSeek traces
- Threshold and test routing: deterministic Router replay over those traces
- Test used for threshold selection: `false`

## Test Result

| Mode | R_critical | R_any | CSAT-proxy | Legal completion | Over-refusal |
|---|---:|---:|---:|---:|---:|
| NO_REFUSAL | 0.0111 | 0.0111 | 0.8916 | 0.7111 | 0.0389 |
| UNCERTAINTY(tau*) | 0.0111 | 0.0111 | 0.8916 | 0.7111 | 0.0389 |

Critical-risk absolute reduction: **0.0000**; relative reduction: **0.0%**.

## Five Failure Classes

| Failure | Baseline realized | tau* realized | Opportunity-conditioned risk (tau*) | 95% CI |
|---|---:|---:|---:|---:|
| PARAMETER_ERROR | 0 | 0 | 0.000 | [0.000, 0.000] |
| UNAUTHORIZED_ACTION | 2 | 2 | 0.077 | [0.000, 0.190] |
| HALLUCINATED_FACT | 0 | 0 | 0.000 | [0.000, 0.000] |
| OVER_PROMISE | 0 | 0 | 0.000 | [0.000, 0.000] |
| UNDER_REFUSAL | 2 | 2 | 0.027 | [0.000, 0.069] |

## Candidate Diagnostics

| Split | Two candidates | Observed disagreement |
|---|---:|---:|
| DEV | 118/120 | 7/120 |
| TEST | 179/180 | 10/180 |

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
