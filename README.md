# E-commerce Customer Service Agent

This repository contains two clearly separated deliverables.

## Future Full Agent

- [Agent architecture spec](docs/AGENT_SPEC.md)
- Target: workflow-orchestrated, policy-guarded, bounded ReAct customer-service Agent.
- Status: architecture defined; implementation not started.

## MVP-0

- [MVP-0 design](mvp-0/docs/MVP_DESIGN.md)
- Target: validate one minimal end-to-end refund tool chain.
- Status: design only.
- Scope: DeepSeek tool call -> Java Runtime -> SQLite tool -> safety check -> trace.

## Local Data

Downloaded datasets are stored under `data/` and intentionally excluded from Git.

