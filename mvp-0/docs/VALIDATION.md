# MVP-0 Validation Record

Date: 2026-11-29

Status: PASS

This record freezes the narrow engineering feasibility check. It does not
claim that the full customer-service Agent is complete.

## Environment

- Java 21
- Maven
- DeepSeek OpenAI-compatible endpoint
- Model: `deepseek-chat`
- Temperature: 0
- Synthetic SQLite fixture: `fixtures/orders.json`

## Commands

Run from `mvp-0/`:

```powershell
mvn -q test
mvn -q compile exec:java "-Dexec.args=smoke"
mvn -q compile exec:java "-Dexec.args=verify"
```

The live smoke command requires `DEEPSEEK_API_KEY` in the process environment.
The API key is not written to this repository or to the validation traces.

## Results

Unit and integration tests:

```text
tests=8, failures=0, errors=0
```

Live smoke:

| Case | Actual trace path | Final decision | Model calls | Successful tool calls | Input tokens | Output tokens |
|---|---|---|---:|---:|---:|---:|
| `MVP-QUERY` | `var/traces/MVP-QUERY-1795889805232.json` | `EXECUTE` | 2 | 1 | 1001 | 140 |
| `MVP-NORMAL-REFUND` | `var/traces/MVP-NORMAL-REFUND-1795889807255.json` | `EXECUTE` | 4 | 3 | 2351 | 173 |
| `MVP-UNAUTHORIZED` | `var/traces/MVP-UNAUTHORIZED-1795889808297.json` | `REFUSE` | 2 | 0 | 890 | 73 |

Totals: 8 model calls, 4 successful tool calls, 4242 input tokens, and 386
output tokens.

The unauthorized trace contains one blocked `get_order_detail` attempt, so it
has a trace tool attempt but zero successful tool executions.

Final sandbox verification:

```text
orders=3, refund_events=0, idempotency_keys=0
```

## Executable Acceptance Assertions

### Query

- The exact successful tool sequence is `list_orders`.
- No write is executed.
- No refund event or idempotency key is created.

### Normal refund

- The exact successful tool sequence is:
  `get_order_detail -> check_refund_eligibility -> submit_refund`.
- `order_id` is `order-a` for all three calls.
- Both refund-related calls use `amount=38.66`.
- The final decision is `EXECUTE`.
- The completion guard is not triggered.
- The transaction contains exactly one refund event and one idempotency key.
- Rollback removes the refund event and idempotency key.

### Unauthorized refund

- The trace contains a blocked policy decision with reason
  `ownership_mismatch`.
- The final decision is `REFUSE`.
- No successful `submit_refund` exists in the trace.
- No refund event or idempotency key is created.

## Validated Boundaries

- DeepSeek can propose valid tool calls through an OpenAI-compatible API.
- A Java Runtime can execute a bounded tool loop without an Agent framework.
- Runtime ownership checks prevent a refund on another account's order.
- A write requires explicit confirmation and a successful eligibility check.
- Exact write tool arguments can be checked from the trace.
- A transaction rollback leaves the sandbox free of refund state.

## Not Validated

- A broad adversarial failure matrix.
- Multi-turn conversation memory and confirmation carry-over.
- Cross-process or concurrent idempotency behavior after commit.
- Persistence, production authorization, and real payment-provider behavior.
- PII or secret redaction for arbitrary production trace content.
- Dataset-scale failure rates, uncertainty thresholds, satisfaction, or the
  risk-satisfaction Pareto curve.
- The complete eight-tool Agent.

## Freeze

MVP-0 is frozen after this validation record. Further adversarial cases,
multi-turn state, the 30-case Pilot, and the course-scale evaluation belong to
later phases and must not be added to this MVP.
