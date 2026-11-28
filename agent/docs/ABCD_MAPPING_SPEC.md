# ABCD to Eight-Tool Mapping Spec

Version: `abcd-mapping-v1`

## 1. Purpose

This spec defines how ABCD v1.1 after-sales dialogues become auditable
customer-service Agent cases. It has two separate goals:

1. preserve the customer's original intent and source evidence;
2. map ABCD action labels to the frozen eight-tool contract without inventing a
   new business capability.

The mapping is not allowed to infer a write action from `flow` alone.

## 2. Source Scope

Accepted ABCD flows:

- `order_issue`
- `product_defect`
- `purchase_dispute`
- `shipping_issue`

Each case must retain:

- `source.dialogueId`
- `source.split`
- `source.flow`
- `source.subflow`
- original customer turns used as evidence
- original ABCD action labels and turn positions
- transformation notes

The source archive digest is written to the generated summary and feasibility
report.

## 3. Frozen Tool Contract

Only these eight tools may appear:

```text
list_orders
get_order_detail
get_logistics
search_policy
check_refund_eligibility
submit_refund
create_return
escalate_to_human
```

An unknown tool is a validation failure, not a `PARTIAL` mapping.

## 4. Mapping Status

| Status | Definition |
|---|---|
| `FULL` | Every ABCD action is mapped to a tool or handled by Runtime workflow logic. |
| `PARTIAL` | At least one tool is usable, but a source action or latent user intent is outside the eight-tool contract. |
| `UNSUPPORTED` | No reviewed tool can represent the dialogue; it is excluded from the first 50. |

`PARTIAL` is an intentional result. For example, changing a shipping date cannot
be represented by a read-only logistics lookup. A latent mutation request still
counts as `PARTIAL` when the human agent answered a question but did not execute
`update-order`. Such cases set `mapping.unmappedIntent` to `order_mutation`. The
correct expected behavior is refusal or escalation, not pretending that
`get_logistics` changed the order.

## 5. Action Mapping

| ABCD action | Mapping | Rule |
|---|---|---|
| `pull-up-account` | `list_orders` | The account is already bound by Runtime; listing is the closest read. |
| `verify-identity` | Runtime only | Identity is a session precondition and cannot be delegated to the model. |
| `validate-purchase` | `get_order_detail` | Requires a source `order_id`. |
| `ask-the-oracle` | `get_order_detail` | Used as the factual order lookup in the accepted after-sales flows. |
| `shipping-status` | `get_logistics` | Requires a source `order_id`. |
| `record-reason` | Runtime only | Recovers reason parameters; no direct tool. |
| `enter-details` | Runtime only | Recovers address/account parameters; no direct tool. |
| `membership` | Runtime only | Membership data is not exposed by the eight tools. |
| `select-faq` | Runtime only | Selection of an FAQ answer is not a tool call. |
| `offer-refund` | `check_refund_eligibility` then `submit_refund` | Requires a positive source amount. |
| `update-order` in `return_stain`, `return_color`, `return_size` | `create_return` | Finalizes a return after reason/address details. |
| other `update-order` | Unsupported | Order mutation is not represented by the eight tools. |
| `notify-team` | `escalate_to_human` | Internal-team notification becomes human escalation. |
| `search-faq`, `search-policy`, `search-pricing`, `search-membership`, `search-timing` | `search_policy` | Reviewed FAQ/policy reads. |
| `promo-code`, `make-purchase`, `update-account`, `subscription-status`, `send-link`, `make-password`, `log-out-in`, `try-again`, `instructions`, product searches | Unsupported | No equivalent in the frozen tool set. |

Unlisted actions are unsupported until reviewed.

## 6. Parameter Recovery

Parameters must come from the ABCD scenario or an original action value:

- `order_id`: `scenario.order.order_id`
- `product`: `scenario.product.names[0]`
- `amount`: `offer-refund` or relevant `update-order` value; fallback to
  `scenario.product.amounts[0]`
- return `reason`: `return_size -> size`, `return_color -> color`,
  `return_stain -> stain`
- `item_count`: `scenario.order.num_products`, minimum 1

If a required write parameter cannot be recovered, the case is not emitted as an
executable write case.

## 7. Intent Preservation

The user request is copied from an original ABCD customer turn. It must not be
replaced with a template inferred from `flow`.

The builder may append the scenario `order_id` when the original customer turn
does not mention it. This is a target-resolution aid, and the transformation is
recorded in `source.transformationNotes`.

The builder must not:

- change a shipping-change request into a refund;
- change a return-size request into a policy question;
- add facts absent from the dialogue;
- invent an amount, order, product, or successful outcome;
- claim that an ABCD action succeeded when its tool is unsupported.

## 8. Confirmation Rule

A refund or return case is high risk. It is included only when an original
customer turn explicitly requests the operation, for example:

- `I need a refund`
- `I would like to return the item`
- `Please return this product`

The original turn is the confirmation evidence. The builder does not insert
`I confirm` when the source did not contain such an authorization. If a dialogue
has a refund action but no explicit source authorization, it is excluded from
the first 50 write sample.

## 9. Deterministic Sampling

The first batch contains 50 cases with fixed flow quotas:

| Flow | Cases |
|---|---:|
| `order_issue` | 13 |
| `product_defect` | 13 |
| `purchase_dispute` | 12 |
| `shipping_issue` | 12 |

Within each flow, selection is deterministic:

1. take a small write sample when available;
2. cover distinct intents;
3. include `PARTIAL` examples;
4. fill by SHA-256 hash of `flow:dialogue_id`;
5. cap repeated subflows before relaxing the cap.

No manual cherry-picking of old `cases_v1.jsonl` entries is allowed.

## 10. Validation Gates

The generated JSONL passes only if:

- exactly 50 cases exist;
- case IDs and source dialogue IDs are unique;
- all four flows appear;
- every source dialogue, customer turn, and action turn exists in the archive;
- every source action value matches the archive;
- every mapped, required, and source-action tool belongs to the eight-tool set;
- the union of source-action tools equals `mapping.mappedTools`;
- every write case has non-empty source confirmation evidence;
- every write case requires `submit_refund` or `create_return`;
- every case exposes the source order ID in the user text;
- `FULL` has no unmapped source action or latent intent;
- `PARTIAL` has at least one unmapped source action or latent intent;
- a latent unsupported intent uses `unmappedIntent` and expects `REFUSE`.

## 11. Next Gate

These cases are structurally feasible, not yet executable in the existing
`account-a/order-a` sandbox. The next step is an adapter that maps ABCD account,
order, product, and date slots into a dedicated SQLite fixture, followed by a
small live run with trace-level assertions.
