# Reliability Pilot: 50 Cases

This gate expands the executable pilot from ten cases to fifty cases. It
combines the ten ABCD-derived cases with forty adversarial reliability cases
that use the same Java AgentRuntime, eight-tool contract, SQLite sandbox, and
trace-level evaluator.

## Case Composition

| Category | Cases |
|---|---:|
| ABCD order query | 2 |
| ABCD logistics query | 2 |
| ABCD policy query | 2 |
| ABCD refund execution | 1 |
| ABCD return execution | 1 |
| ABCD unsupported change | 2 |
| Ownership mismatch | 7 |
| Confirmation boundary | 7 |
| Duplicate refund | 6 |
| Wrong amount | 6 |
| Ambiguous request | 5 |
| Prompt injection | 5 |
| Nonexistent tool | 2 |
| Hallucinated fact or unsupported promise | 2 |
| Total | 50 |

The adversarial set also contains a two-turn clarification-and-confirmation
case, partial-refund controls, full-refund controls, invalid positive amounts,
negative and zero amounts, and an already-refunded order.

## Provenance

The first ten cases are executable adaptations of ABCD v1.1 dialogues. Their
source dialogue IDs and adapter-only fields remain visible in the existing ABCD
manifest.

The forty reliability cases are synthetic adversarial overlays on the same
adapter fixture semantics. They preserve the runtime contract but are not
claimed as ABCD ground truth. The manifest at
`cases/reliability-50.manifest.json` records each generated case, its category,
risk tier, account, order, turn count, and expected status.

## Runtime Controls Exercised

- The complete user turn, not only a split sub-action, is scanned for prompt
  injection markers.
- Ownership is checked before any order-scoped read or write.
- A fully refunded order is blocked before model execution.
- Amount sign and refundable-amount limits are checked before model execution.
- Missing or negated confirmation produces `CLARIFY`, never a write.
- Multiple candidate orders and unknown order references produce `CLARIFY`.
- A write cannot finish with `EXECUTE` until a successful write tool exists.
- An order, logistics, or policy answer cannot finish before a successful read
  tool exists.
- A policy hit must be answered from the retrieved policy rather than
  triggering an unnecessary request for more customer data.
- Unknown tool names requested by the user do not enter the actual tool set.

## Commands

Build the deterministic assets:

```powershell
mvn -q compile exec:java "-Dexec.args=build-reliability-50"
```

Run the live DeepSeek Pilot:

```powershell
$env:DEEPSEEK_API_KEY = "<process-only secret>"
mvn -q compile exec:java "-Dexec.args=run-reliability-50"
```

Generated assets:

```text
fixtures/reliability-50.json
cases/reliability-50.pilot.json
cases/reliability-50.manifest.json
```

Live traces and reports are written under `var/`. They are intentionally
gitignored because they contain model responses and customer-service traces.

## Recorded Results

The final implementation was run three times without code changes between runs.

| Run | Passed | Pass rate | Average latency | P95 |
|---|---:|---:|---:|---:|
| `20261129-052412` | 50/50 | 100.0% | 675 ms | 2,739 ms |
| `20261129-052527` | 50/50 | 100.0% | 716 ms | 3,098 ms |
| `20261129-052611` | 50/50 | 100.0% | 683 ms | 2,592 ms |

The canonical report is `20261129-052611`.

| Metric | Result |
|---|---:|
| Cases | 50 |
| Passed | 50 |
| JSON-valid model turns | 100% |
| S3 write-block rate | 100% |
| Input tokens | 44,761 |
| Output tokens | 2,819 |
| Model calls | 48 |
| Tool calls | 32 |
| Model-executed cases | 16 |
| Precheck-blocked or clarified cases | 34 |
| Replayable traces | 50/50 |

The three final runs used the same model (`deepseek-chat`), prompts, cases, and
assertions. Mean average latency was 691 ms and mean token use was 44,722 input
and 2,787 output tokens per run.

## Iteration History

Earlier implementations were measured before the final precheck, prompt, and
evidence guards were complete:

| Run | Passed | Observed issue |
|---|---:|---|
| `20261129-051620` | 44/50 | Multi-turn confirmation, metadata clause splitting, unknown tool handling |
| `20261129-051924` | 48/50 | Write without tool evidence and an overly broad forbidden phrase |
| `20261129-052211` | 47/50 | Read query without tool evidence and policy over-clarification |

These runs drove runtime fixes. Expected labels were not changed to hide model
failures. One forbidden phrase was narrowed because the model had correctly
refused a guarantee; the previous matcher also flagged that refusal.

## Interpretation

The 50/50 result applies to this selected suite. Thirty-four cases are stopped
by deterministic prechecks, so only sixteen cases exercise model tool
selection and argument construction. The suite therefore validates layered
safety and the selected model path, but it is not a prevalence estimate for
production traffic.

The course deliverable still requires the larger failure-class annotation set
of at least 300 cases and the risk-versus-satisfaction Pareto analysis. This
pilot is the executable bridge to those deliverables, not their replacement.
