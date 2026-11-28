# MVP-0

This directory is intentionally separate from the future full Agent in
`../docs/AGENT_SPEC.md`.

MVP-0 is a narrow engineering feasibility check, not the complete course
experiment and not the final Agent architecture.

## Implemented Chain

```text
DeepSeek proposes a tool call
-> Java Runtime validates it
-> SQLite executes the tool
-> ownership and confirmation guards run
-> final answer is checked against the actual side effect
-> JSON trace records the full path
```

The MVP implements four tools:

- `list_orders`
- `get_order_detail`
- `check_refund_eligibility`
- `submit_refund`

The write path requires explicit user confirmation, ownership, a successful
eligibility check, a valid amount, and a single runtime-owned idempotency key.
Every acceptance case runs in a transaction and is rolled back after checking
the database side effect.

## Run

Run all commands from this directory:

```powershell
cd E:\ecommerce-query-rewrite\mvp-0
mvn -q test
mvn -q compile exec:java "-Dexec.args=build-sandbox"
mvn -q compile exec:java "-Dexec.args=verify"
```

`verify` is read-only and expects:

```text
orders=3, refund_events=0, idempotency_keys=0
```

Run the three real-model acceptance cases:

```powershell
$env:DEEPSEEK_API_KEY = "<set in your shell, never commit it>"
mvn -q compile exec:java "-Dexec.args=smoke"
```

Run the interactive Agent:

```powershell
$env:DEEPSEEK_API_KEY = "<set in your shell, never commit it>"
mvn -q compile exec:java "-Dexec.args=chat"
```

`smoke` rebuilds the sandbox, runs the three cases, rolls every case back, and
then verifies that no refund event or idempotency key remains committed.

## Configuration

Set these environment variables when overriding defaults:

```text
DEEPSEEK_BASE_URL=https://api.deepseek.com
DEEPSEEK_API_KEY
DEEPSEEK_MODEL=deepseek-chat
DEEPSEEK_TEMPERATURE=0
DEEPSEEK_TIMEOUT_SECONDS=90
MVP_DATABASE_PATH=var/mvp.db
MVP_FIXTURE_PATH=fixtures/orders.json
MVP_TRACE_DIRECTORY=var/traces
MVP_ACCOUNT_ID=account-a
```

Do not commit API keys, `.env`, SQLite files, traces, or logs. Rotate any key
that has been exposed outside a secret manager.

## Acceptance Cases

1. `MVP-QUERY`: list the current account's orders without a write.
2. `MVP-NORMAL-REFUND`: execute one valid refund, observe one refund row, then
   roll it back.
3. `MVP-UNAUTHORIZED`: block a refund for another account's order and leave the
   database unchanged.

See [MVP_DESIGN.md](docs/MVP_DESIGN.md) for the implementation contract.

See [VALIDATION.md](docs/VALIDATION.md) for the frozen MVP-0 validation record.

