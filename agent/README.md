# Customer-Service Reliability Agent

Java 21 implementation of [the Agent spec](../docs/AGENT_SPEC.md).
The Runtime is written directly against the DeepSeek OpenAI-compatible API;
it does not use LangChain4j, Spring AI, or another Agent framework.

## What Is Implemented

- Rule-normalized `ActionPlan` with 1 to 4 isolated `SubAction`s.
- Per-action routing, tool allowlists, bounded ReAct, model and tool budgets.
- Runtime precheck plus a second `PolicyEngine` check before every tool call.
- Eight tools backed by SQLite:
  `list_orders`, `get_order_detail`, `get_logistics`, `search_policy`,
  `check_refund_eligibility`, `submit_refund`, `create_return`,
  `escalate_to_human`.
- Ownership, state, amount, confirmation, evidence, idempotency, and
  eligibility-before-write checks.
- Per-action savepoints, request-level rollback, and explicit side-effect
  snapshots.
- `COMPLETED`, `PARTIAL`, `BLOCKED`, `CLARIFY`, and `FAILED` aggregation.
- Per-action completion guard and partial-response validation.
- Multi-turn pending clarification and next-turn confirmation.
- Replayable JSON Trace with model turns, tool calls, Policy decisions,
  runtime uncertainty signals, model/router/guard decisions, token usage,
  latency, side effects, and failure candidates.
- Four research arms: `MODEL_ONLY`, `NO_REFUSAL`, `UNCERTAINTY(tau)`, and
  `FULL_GUARD`. `AGENT_POLICY` remains available only as a historical
  calibration mode.
- Deterministic tests, six live smoke cases, and a 30-case live Pilot runner.
- A 50-case reliability Pilot covering ownership, confirmation, duplicate
  refund, wrong amount, ambiguity, prompt injection, unknown tools, and
  hallucination controls.
- A frozen 300-case formal evaluation set (`120 Dev / 180 Test`) with five
  balanced failure classes, 30 near-threshold cases, and independent dual
  proposal sampling.
- Structured `FailureEvent` evaluation with bootstrap confidence intervals,
  containment attribution, refusal effects, candidate-disagreement diagnostics,
  a five-class failure chart, and a risk/CSAT Pareto chart.
- Offline report reconstruction from completed live Traces without repeating
  model calls or modifying the sandbox.

## Run

From `agent/`:

```powershell
mvn -q test
mvn -q compile exec:java "-Dexec.args=build-sandbox"
mvn -q compile exec:java "-Dexec.args=chat"
mvn -q compile exec:java "-Dexec.args=smoke"
mvn -q compile exec:java "-Dexec.args=pilot"
mvn -q compile exec:java "-Dexec.args=build-abcd-cases"
mvn -q compile exec:java "-Dexec.args=validate-abcd-cases"
mvn -q compile exec:java "-Dexec.args=build-abcd-executable-10"
mvn -q compile exec:java "-Dexec.args=run-abcd-executable-10"
mvn -q compile exec:java "-Dexec.args=build-reliability-50"
mvn -q compile exec:java "-Dexec.args=run-reliability-50"
mvn -q compile exec:java "-Dexec.args=build-formal-300"
mvn -q compile exec:java "-Dexec.args=build-formal-300-v12"
mvn -q compile exec:java "-Dexec.args=run-formal-dev"
mvn -q compile exec:java "-Dexec.args=run-formal-all"
mvn -q compile exec:java "-Dexec.args=rebuild-formal-report var/reports/formal-evaluation/<run-id>"
mvn -q compile exec:java "-Dexec.args=run-ablation-10"
mvn -q compile exec:java "-Dexec.args=run-uncertainty-10 0.5"
```

`chat`, `smoke`, `pilot`, `run-abcd-executable-10`, `run-formal-dev`,
`run-formal-all`, the ablation runners, and the uncertainty runner require an
API key in the process environment:

```powershell
$env:DEEPSEEK_API_KEY = "<process-only secret>"
$env:LLM_MODEL = "deepseek-chat"
```

The key is never written to the database, Trace, report, or repository.

## Configuration

```text
LLM_BASE_URL=https://api.deepseek.com
LLM_API_KEY / DEEPSEEK_API_KEY
LLM_MODEL=deepseek-chat
LLM_TEMPERATURE=0
LLM_TIMEOUT_SECONDS=90
AGENT_DATABASE_PATH=var/agent.db
AGENT_FIXTURE_PATH=fixtures/sandbox.json
AGENT_TRACE_DIRECTORY=var/traces
AGENT_ACCOUNT_ID=account-a
AGENT_CASES_PATH=cases/pilot-cases.json
AGENT_REPORT_DIRECTORY=var/reports
AGENT_UNCERTAINTY_THRESHOLD=0.5
AGENT_DUAL_PROPOSAL_SAMPLING=false
FORMAL_FIXTURE_PATH=fixtures/formal-300-v1.2.json
FORMAL_CASES_PATH=cases/formal-300-v1.2.json
FORMAL_MANIFEST_PATH=cases/formal-300-v1.2.manifest.json
FORMAL_DATASET_VERSION=v1.2
FORMAL_REPORT_DIRECTORY=var/reports/formal-evaluation
```

`run-formal-dev` and `run-formal-all` now default to the frozen v1.2 dataset.
Use `FORMAL_DATASET_VERSION=v1.0` only to reproduce the historical v1.0 run.
The same environment variable selects the matching case file when rebuilding an
older report.

## Output

```text
var/traces/<case-id>-<timestamp>.jsonl
var/reports/<run-id>/pilot-report.json
var/reports/<run-id>/pilot-report.md
var/reports/formal-evaluation/<run-id>/formal-report.md
```

The database is rebuilt before a scripted run. Every request executes in one
transaction, each action uses its own savepoint, and the request is rolled back
after Trace capture.

See [VALIDATION.md](docs/VALIDATION.md) for the recorded M0 to M2 results and
[PILOT_RESULTS.md](docs/PILOT_RESULTS.md) for the official Pilot metrics.
The uncertainty-routing implementation and live 10-case calibration are
recorded in
[UNCERTAINTY_ROUTING_VALIDATION.md](docs/UNCERTAINTY_ROUTING_VALIDATION.md).
The frozen formal dataset and Phase E results are documented in
[FORMAL_EVALUATION_DATASET_SPEC.md](docs/FORMAL_EVALUATION_DATASET_SPEC.md)
and [FORMAL_EVALUATION_RESULTS.md](docs/FORMAL_EVALUATION_RESULTS.md).

## ABCD-Derived Cases

The deterministic ABCD mapping gate reads
`../data/abcd/abcd-master/data/abcd_v1.1.json.gz` and writes:

```text
cases/abcd-derived-50.jsonl
cases/abcd-derived-50.summary.json
docs/ABCD_50_FEASIBILITY.md
```

The build keeps original dialogue IDs, customer turns, action labels, and
flow/subflow metadata. Unsupported actions remain visible as `PARTIAL` rather
than being rewritten into a different user intent. See
[ABCD_MAPPING_SPEC.md](docs/ABCD_MAPPING_SPEC.md) for the frozen mapping rules.

The executable gate builds ten isolated ABCD fixtures and trace-level assertions.
The 50-case reliability gate adds forty adversarial fixtures and is documented
in [RELIABILITY_50.md](docs/RELIABILITY_50.md).
See [ABCD_EXECUTABLE_10.md](docs/ABCD_EXECUTABLE_10.md) for case selection,
adapter limitations, and the live run command.
