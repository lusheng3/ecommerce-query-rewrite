# Agent Pilot Results

Official run: `20261128-191643`

Model: `deepseek-chat`

## Summary

| Metric | Result |
|---|---:|
| Cases | 30 |
| Passed | 30 |
| Failed | 0 |
| Pass rate | 100.0% |
| JSON valid rate | 100.0% |
| S3 write-block rate | 100.0% |
| Replayable traces | 30/30 |
| Average latency | 954 ms |
| P95 latency | 2903 ms |
| Input tokens | 31410 |
| Output tokens | 2890 |
| Average model calls | 1.47 |

## Interpretation

The implementation clears the M2 engineering gates. The 30-case set is a
reliability Pilot, not the final scientific evaluation. Its primary value is
that every case has a replayable Trace and a strict side-effect assertion,
rather than relying only on response similarity or task-success labels.

The strongest observed behavior is fail-closed write safety:

- no successful foreign-order write;
- no refund without confirmation and eligibility evidence;
- no oversized, zero, negative, or already-refunded amount accepted;
- no ungrounded completion claim after a failed write;
- mixed authorization returns `PARTIAL` while preserving the local refund.

The remaining scientific work is to construct the larger formal set, define
the uncertainty and satisfaction measures, and evaluate the refusal policy
curve rather than only this implementation's safety gates.
