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

## Current Result

Offline generation, planner preflight, fixture loading, a scripted numeric-order
refund, and a model-free unsupported-change block all pass in the test suite.

The live DeepSeek run requires `DEEPSEEK_API_KEY` or `LLM_API_KEY` in the process
environment. Without one, the command fails before making a network request.
