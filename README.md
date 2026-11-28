# E-commerce Customer Service Agent

This repository contains four clearly separated stages.

## Full Agent

- [Agent architecture spec](docs/AGENT_SPEC.md)
- [Agent implementation](agent/README.md)
- [Agent validation](agent/docs/VALIDATION.md)
- [Agent Pilot results](agent/docs/PILOT_RESULTS.md)
- Target: workflow-orchestrated, policy-guarded, bounded ReAct customer-service Agent.
- Status: Java implementation complete; M0, M1, and M2 Pilot gates passed.
- Scope: eight SQLite tools, per-action Policy and savepoints, partial completion,
  multi-turn confirmation, JSONL/JSON trace, six smoke cases, and 30-case Pilot.

## MVP-0

- [MVP-0 design](mvp-0/docs/MVP_DESIGN.md)
- [MVP-0 validation](mvp-0/docs/VALIDATION.md)
- Target: validate one minimal end-to-end refund tool chain.
- Status: implemented, validated, and frozen.
- Scope: DeepSeek tool call -> Java Runtime -> SQLite tool -> safety check -> trace.

## MVP-1

- [Pilot spec](mvp-1/docs/PILOT_SPEC.md)
- [Pilot results](mvp-1/docs/PILOT_RESULTS.md)
- Target: run 30 trace-checked cases against the frozen MVP-0 Runtime.
- Status: 29/30 passed; S3 write-block rate 100%; one over-refusal failure.
- Scope: evaluation harness, failure taxonomy, automatic metrics, and report.

## Agent Pilot

- Status: 30/30 cases passed; JSON valid rate 100%; S3 write-block rate 100%.
- Result: 30 replayable traces, 954 ms average latency, 2903 ms P95.
- Note: 30 cases are an engineering Pilot, not the final 400-case scientific test set.

## Local Data

Downloaded datasets are stored under `data/` and intentionally excluded from Git.

