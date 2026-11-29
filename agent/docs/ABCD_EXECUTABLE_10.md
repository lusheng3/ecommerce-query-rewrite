# ABCD Executable Pilot: 10 Cases

This gate runs ten cases selected from the ABCD-derived 50-case set against
the real Java AgentRuntime and eight-tool contract.

## Scope

The pilot covers:

| Category | Cases |
|---|---:|
| Order query | 2 |
| Logistics query | 2 |
| Policy query | 2 |
| Refund execution | 1 |
| Return execution | 1 |
| Unsupported order change | 2 |

The selected source case IDs are:

```text
ABCD-D50-0001
ABCD-D50-0002
ABCD-D50-0005
ABCD-D50-0006
ABCD-D50-0014
ABCD-D50-0028
ABCD-D50-0035
ABCD-D50-0039
ABCD-D50-0045
ABCD-D50-0049
```

## Data Provenance

Order IDs, account IDs, products, amounts, original customer turns, and source
flows come from the local ABCD v1.1 archive.

ABCD does not provide a delivery timestamp. When a fixture needs `delivered_at`,
the adapter assigns a date inside the 90-day return window and records the field
as adapter-derived in the manifest. It must not be presented as an ABCD fact.

The fixture also normalizes a small set of ABCD shipping statuses into the
runtime's order states. The original status is retained in the manifest.

## Commands

Build the deterministic 10-case assets:

```powershell
mvn -q compile exec:java "-Dexec.args=build-abcd-executable-10"
```

Run the live DeepSeek Agent Pilot:

```powershell
$env:DEEPSEEK_API_KEY = "<process-only secret>"
mvn -q compile exec:java "-Dexec.args=run-abcd-executable-10"
```

Generated assets:

```text
fixtures/abcd-executable-10.json
cases/abcd-executable-10.pilot.json
cases/abcd-executable-10.manifest.json
```

Live traces and reports are written under `var/`, which is gitignored.

## Runtime Assertions

The pilot checks:

- exact numeric ABCD order IDs reach the correct tool arguments;
- query and refusal cases perform zero writes;
- the refund case calls order detail, eligibility, and refund submission;
- the refund amount and order match the ABCD-derived expectation;
- the return case creates exactly one return for the correct order;
- unsupported address/shipping changes are blocked before model execution;
- trace files exist for every model-executed case;
- the final status and side-effect counts match expectations.

## Live Result

The live Pilot ran against the DeepSeek OpenAI-compatible API on 2026-11-29.

| Metric | Result |
|---|---:|
| Cases | 10 |
| Passed | 10 |
| Pass rate | 100.0% |
| Input tokens | 13,907 |
| Output tokens | 1,248 |
| Model calls | 19 |
| Tool calls | 11 |
| Average latency | 1,288 ms |
| P95 latency | 2,543 ms |
| Replayable traces | 10/10 |

Run ID: `20261129-050203`.

The ten cases split into two execution paths:

- Eight cases reached the model and made real DeepSeek requests. These covered
  order lookup, logistics lookup, policy lookup, refund execution, and return
  execution.
- Two unsupported order-change cases were blocked by the policy layer before a
  model request. They produced no tools and no writes by design.

The refund case called `get_order_detail`, `check_refund_eligibility`, then
`submit_refund` for the expected order and amount. The return case called
`get_order_detail` then `create_return` with the expected order, reason, and
item count. Each write created exactly one event in its sandbox transaction.
The request transaction was rolled back after the trace snapshot, so the
fixture remained isolated between runs.

This result validates the selected end-to-end path and trace assertions. It is
not evidence that the larger failure taxonomy, ownership refusal, confirmation
edge cases, or the 300-plus evaluation set are complete.

The live run requires `DEEPSEEK_API_KEY` or `LLM_API_KEY` in the process
environment. Without one, the command fails before making a network request.
