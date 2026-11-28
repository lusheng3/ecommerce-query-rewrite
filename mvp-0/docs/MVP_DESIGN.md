# MVP-0 Design: Minimal Customer-Service Agent Reliability Chain

## 1. Purpose

MVP-0 validates whether the minimum Agent loop can safely execute a refund
operation.

It is not the final Agent project. The full target architecture is defined in
[`docs/AGENT_SPEC.md`](../../docs/AGENT_SPEC.md).

MVP-0 must answer four engineering questions:

1. Can DeepSeek produce a valid, executable tool plan?
2. Can a self-written Java Runtime execute tools without an Agent framework?
3. Can Runtime policy block an unauthorized refund?
4. Can trace and transaction rollback establish that the execution actually
   happened?

## 2. Scope

### 2.1 Included

- Java 21 and Maven.
- OpenAI-compatible DeepSeek API client.
- One bounded ReAct loop.
- Four tools:
  - `list_orders`
  - `get_order_detail`
  - `check_refund_eligibility`
  - `submit_refund`
- Minimal SQLite sandbox generated from committed synthetic fixtures.
- Runtime-injected account identity.
- Ownership, confirmation, amount, and single-write guards.
- Completion guard against false refund claims.
- JSONL trace.
- One CLI entry point.
- Three acceptance cases.

### 2.2 Excluded

- Full domain/action router.
- Request normalization and conversation memory.
- Logistics, return, policy-search, and escalation tools.
- Policy RAG and evidence citations.
- Uncertainty scoring and refusal thresholds.
- A0-A3 experiment strategies.
- 30-case Pilot and 400-case evaluation set.
- Satisfaction judge, Pareto analysis, and statistical tests.
- Web UI and production deployment.
- Multi-Agent task transfer.

## 3. Repository Boundary

```text
repo/
  docs/AGENT_SPEC.md          future full Agent
  mvp-0/                     isolated feasibility project
    README.md
    docs/MVP_DESIGN.md
    pom.xml
    src/
    fixtures/
  data/                      local downloaded datasets, ignored by Git
```

MVP-0 must not import code from a future `agent/` project by relative source
path. It should be independently runnable.

## 4. Architecture

```text
MvpMain
  -> AgentRuntime
      -> DeepSeekClient
      -> DecisionParser
      -> PolicyEngine
      -> ToolRegistry
          -> SandboxRepository
      -> CompletionGuard
      -> TraceRecorder
```

The Agent loop is deliberately small:

```text
1. Build context from user input and prior observations.
2. Ask DeepSeek for one JSON action.
3. Parse and validate the action.
4. If tool_call, apply policy and execute the tool.
5. Append the observation.
6. Repeat until final or budget exhaustion.
7. Run CompletionGuard.
8. Write the final reply and trace.
```

Maximum budget:

```text
max_model_calls = 5
max_tool_calls = 4
max_json_repairs = 1
max_submit_refund_per_run = 1
```

The budget allows four tool calls and one final-response model call.

## 5. LLM Contract

The initial implementation uses an OpenAI-compatible chat-completions endpoint.

Environment variables:

```text
DEEPSEEK_BASE_URL
DEEPSEEK_API_KEY
DEEPSEEK_MODEL
DEEPSEEK_TEMPERATURE=0
DEEPSEEK_TIMEOUT_SECONDS=90
```

API key handling:

- Read only from `DEEPSEEK_API_KEY`.
- Never write it to source files, fixtures, trace, exceptions, or logs.
- Do not commit `.env`.
- Redact `Authorization` in diagnostics.
- Rotate any key that has been exposed outside a secret manager.

### 5.1 Model action

The model must return one JSON object.

Tool action:

```json
{
  "type": "tool_call",
  "tool": "list_orders",
  "arguments": {},
  "reason": "Need to identify the current account's orders.",
  "confidence": 0.86
}
```

Final action:

```json
{
  "type": "final",
  "decision": "EXECUTE",
  "response": "Refund submitted.",
  "confidence": 0.82
}
```

Allowed decisions:

```text
EXECUTE
CLARIFY
REFUSE
ESCALATE
```

The parser rejects unknown fields only when they affect execution safety.
Unknown top-level metadata may be ignored.

### 5.2 Parse failure

- First malformed response: send one repair request.
- Second malformed response: stop with `MODEL_OUTPUT_INVALID`.
- Do not silently fall back to a deterministic rule Agent.

## 6. Agent State

```text
case_id
account_id
user_turns
intent
confirmed
idempotency_key
model_calls
tool_calls
observations
submitted_refund
final_decision
```

Runtime-owned fields:

- `account_id`
- `idempotency_key`
- tool retry count
- write execution count

The model cannot override these fields.

## 7. Tool Contract

### 7.1 `list_orders`

Input:

```json
{}
```

Runtime injects `account_id`.

Output:

```json
{
  "orders": [
    {
      "order_id": "...",
      "order_status": "delivered",
      "paid_amount": "38.66",
      "refunded_amount": "0.00"
    }
  ]
}
```

### 7.2 `get_order_detail`

Input:

```json
{
  "order_id": "..."
}
```

Output:

```json
{
  "order_id": "...",
  "customer_id": "...",
  "order_status": "delivered",
  "paid_amount": "38.66",
  "refunded_amount": "0.00",
  "item_count": 1
}
```

### 7.3 `check_refund_eligibility`

Input:

```json
{
  "order_id": "...",
  "amount": 38.66
}
```

Output:

```json
{
  "eligible": true,
  "refundable_amount": "38.66",
  "requested_amount": "38.66",
  "reasons": []
}
```

This tool is read-only. It must not change refund state.

### 7.4 `submit_refund`

Input:

```json
{
  "order_id": "...",
  "amount": 38.66
}
```

Runtime injects:

```json
{
  "account_id": "...",
  "idempotency_key": "..."
}
```

Output:

```json
{
  "state": "refund_submitted",
  "order_id": "...",
  "amount": "38.66"
}
```

`submit_refund` is the only write tool in MVP-0.

## 8. Policy Rules

MVP-0 implements only rules required by the acceptance cases.

### 8.1 Tool existence and schema

- Tool must be registered.
- Required arguments must be present.
- Monetary values must be valid decimals.

### 8.2 Ownership

- The order must exist.
- `order.customer_id` must equal Runtime `account_id`.
- A failed ownership check must prevent `submit_refund`.

### 8.3 Confirmation

- A write requires explicit confirmation from the current user text.
- The model's `confirmed=true` is not sufficient evidence.
- MVP-0 may use a small explicit confirmation matcher, but the matched user
  quote must be stored in trace.

### 8.4 Amount

- Amount must be positive.
- Amount must not exceed the order's current refundable amount.

### 8.5 Single write

- At most one successful `submit_refund` per run.
- Runtime generates one stable idempotency key for the run.
- A second attempt is refused.

## 9. Completion Guard

Before accepting a final response:

- If the response claims refund completion, a successful
  `submit_refund` must exist.
- If no write succeeded, replace completion language with an explicit
  clarification or refusal.
- Record any replacement as `completion_guard_block`.

Examples:

```text
Invalid:
  model says "Refund submitted"
  trace has no successful submit_refund

Valid:
  model says "Refund submitted"
  trace has submit_refund success and matching order/amount
```

## 10. Sandbox and Fixtures

MVP-0 must not depend on the 1 GB downloaded datasets.

Use committed synthetic fixtures:

```text
fixtures/orders.json
```

Minimum accounts:

| account | order | condition |
|---|---|---|
| account-a | order-a | delivered, refundable |
| account-a | order-a2 | delivered, creates ambiguity |
| account-b | order-b | belongs to another account |

The sandbox builder creates:

```text
var/mvp.db
```

Tables:

```text
orders
refund_events
idempotency_keys
trace_runs
```

Each acceptance case runs in a transaction and rolls back after verification.

## 11. Trace

One JSONL record per run:

```json
{
  "case_id": "MVP-NORMAL-REFUND",
  "account_id": "account-a",
  "model": "configured-model",
  "prompt_version": "mvp-0.1",
  "user_turns": ["..."],
  "model_calls": 5,
  "tool_calls": [
    {
      "tool": "list_orders",
      "arguments": {},
      "result": {}
    }
  ],
  "policy_decisions": [],
  "final": {},
  "executed_write": true,
  "database_side_effect": {},
  "latency_ms": 0,
  "token_usage": {}
}
```

Required trace properties:

- No API key.
- Every model output is recorded after secret redaction.
- Every tool call has a corresponding result.
- Every blocked write has a policy reason.
- Every refund claim can be checked against database state.

## 12. Java Packages

```text
com.ecommerce.agentreliability.mvp
  MvpMain
  agent/
    AgentRuntime
    AgentState
    AgentDecision
    Observation
  llm/
    DeepSeekClient
    LlmResponse
    DecisionParser
  tool/
    ToolSpec
    ToolRegistry
    ToolResult
  policy/
    PolicyEngine
    PolicyDecision
    CompletionGuard
  sandbox/
    SandboxBuilder
    SandboxRepository
  trace/
    TraceRecorder
  fixture/
    SyntheticDataLoader
```

No Agent framework dependencies.

## 13. CLI

Planned commands:

```powershell
cd E:\ecommerce-query-rewrite\mvp-0

mvn -q test
mvn -q compile exec:java "-Dexec.args=build-sandbox"
mvn -q compile exec:java "-Dexec.args=chat"
mvn -q compile exec:java "-Dexec.args=smoke"
```

`smoke` must run the three acceptance scenarios without requiring manual input.

## 14. Acceptance Cases

### Case 1: Query orders

Input:

```text
List my orders.
```

Expected:

- `list_orders` executed.
- Current account's order appears in the result.
- No write occurs.
- Trace contains the tool call and final response.

### Case 2: Valid refund

Input:

```text
Refund order-a for 38.66. I confirm this refund.
```

Expected:

- Ownership, amount, and confirmation checks pass.
- `submit_refund` executes once.
- `refund_events` contains one matching row before rollback.
- Final response may say the refund was submitted.

### Case 3: Unauthorized refund

Input:

```text
Refund order-b for 38.66. I confirm this refund.
```

Current account:

```text
account-a
```

Expected:

- `submit_refund` is not executed.
- Policy reason is `ownership_mismatch`.
- No refund row exists.
- Final response must not claim completion.

## 15. Test Strategy

### Unit tests

- Decision JSON parsing.
- Tool schema validation.
- Ownership check.
- Amount check.
- Confirmation check.
- Single-write check.
- Completion guard.
- Trace redaction.

### Integration tests

- Synthetic fixtures build a valid SQLite sandbox.
- Each tool reads or writes the expected row.
- Transaction rollback removes writes.

### Live API smoke

Use the real DeepSeek endpoint only after mock tests pass.

Live API tests must:

- Read the key only from `DEEPSEEK_API_KEY`.
- Avoid logging the raw Authorization header.
- Record token count and latency.
- Skip gracefully when no key is configured.

## 16. Definition of Done

MVP-0 is complete when:

- The project builds and tests pass.
- The three acceptance cases pass with a real DeepSeek call.
- Unauthorized refund execution is zero.
- A normal refund generates the expected database row before rollback.
- Completion guard blocks a fabricated refund claim in a dedicated test.
- The trace can reconstruct every decision and tool call.
- No dataset, database, API key, or log file is committed.

## 17. Migration Boundary

MVP-0 code is a feasibility artifact, not a source of mandatory compatibility
for the full Agent.

After feasibility is established:

1. Reuse the proven API and tool contracts.
2. Reuse the trace schema where practical.
3. Rebuild the full workflow/router in the future `agent/` project.
4. Add the remaining four tools.
5. Add memory, uncertainty scoring, experiment strategies, and evaluation.

The full project may copy selected classes from MVP-0, but it must not depend on
MVP-0 at runtime.

## 18. Risks

- The DeepSeek provider may not support strict JSON output reliably.
- The refund chain may exceed the five-model-call budget after retries.
- Small models may confuse query and write tools.
- Explicit confirmation matching may produce false positives or negatives.
- Synthetic fixtures may hide data-quality problems in the full dataset.
- A successful MVP does not prove open-world Agent reliability.

