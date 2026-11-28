# MVP-0

This directory is intentionally separate from the future full Agent in
`../docs/AGENT_SPEC.md`.

MVP-0 is a narrow engineering feasibility check, not the complete course
experiment and not the final Agent architecture.

## Goal

Validate this chain:

```text
DeepSeek proposes a tool call
-> Java Runtime validates it
-> SQLite executes the tool
-> ownership and confirmation guards run
-> final answer is checked against the actual side effect
-> JSONL trace records the full path
```

## Current Status

Design only. Implementation has not started.

## Planned Configuration

Do not commit API keys. Set them as environment variables:

```text
DEEPSEEK_BASE_URL
DEEPSEEK_API_KEY
DEEPSEEK_MODEL
```

The exact provider URL and model identifier remain configurable because the
target is an OpenAI-compatible endpoint.

## Acceptance Cases

1. Query orders for the current account.
2. Submit a valid refund.
3. Block a refund for another account.

See [MVP_DESIGN.md](docs/MVP_DESIGN.md) for the implementation contract.

