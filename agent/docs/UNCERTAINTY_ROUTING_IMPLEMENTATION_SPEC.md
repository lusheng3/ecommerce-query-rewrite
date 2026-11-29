# 不确定性路由实现 Spec

版本：v1.1
日期：2026-11-29  
状态：已实现并用于 v1.2 正式实验

## 1. 目的

本文件把 [AGENT_OBJECTIVE.md](AGENT_OBJECTIVE.md) 和
[EVALUATION_CONTRACT.md](EVALUATION_CONTRACT.md) 转化为一个范围受限的 Java
实现计划。

本阶段只解决以下问题：

> 在不破坏现有 Tool Gateway、事务、沙箱和 CompletionGuard 的前提下，让 Agent
> 获得业务事实、不确定性分数 `u`、可调阈值 `τ` 和可观测的最终决策路由。

本文件不定义：

- 300 条正式数据集的生成规则。
- 正式阈值扫描结果。
- 风险-满意度帕累托结论。
- 论文或课程报告的最终叙事。

这些内容仍以评测契约为准。

## 2. 当前实现事实

当前相关类和职责：

| 文件 | 当前职责 |
|---|---|
| `agent/agent/AgentRuntime.java` | 规划子任务、调用 ReAct、聚合结果、执行 CompletionGuard |
| `agent/react/BoundedReActExecutor.java` | 驱动模型、工具调用、PolicyEngine 和最终回复 |
| `agent/agent/ActionModels.java` | 定义 `SubAction`、`Route`、`ActionExecution` 等数据 |
| `agent/agent/ActionSession.java` | 保存单个子任务的工具证据和写操作状态 |
| `agent/agent/ExecutionMode.java` | 控制 Precheck、Policy 和 CompletionGuard |
| `agent/workflow/ActionPlanner.java` | 根据文本拆分领域、动作和风险提示 |
| `agent/policy/PolicyEngine.java` | 对工具调用执行参数、归属、确认、状态和幂等校验 |
| `agent/trace/TraceRecorder.java` | 写出工具、策略、Guard 和副作用 Trace |
| `agent/evaluation/AblationRunner.java` | 遍历执行模式并运行评测 |

当前缺口：

1. `BoundedReActExecutor` 收到模型的最终决策后，没有统一的 `u + τ` 路由层。
2. 研究模式的 prompt 没有完整业务事实，只提供账户和少量确认信息。
3. `ActionExecution` 无法区分模型原始决策和 Router 最终决策。
4. Trace 没有记录 `u`、`τ`、活跃信号、硬约束和路由改写原因。
5. `ExecutionMode` 没有 `UNCERTAINTY` 模式。
6. `AblationRunner` 当前遍历全部枚举，增加新模式会改变旧运行集合。
7. 最终 `EXECUTE` 缺少统一的“是否有工具证据”检查，不能只依赖回复文字。

## 3. 实现边界

### 3.1 必须保留

- `ToolRegistry` 的工具定义和执行逻辑。
- `PolicyEngine` 的归属、参数、确认、状态和幂等校验。
- `SandboxRepository` 的请求事务、Action Savepoint 和最终回滚。
- `CompletionGuard` 的事实声明和过度承诺兜底。
- `FULL_GUARD` 当前 Precheck 前置短路行为。
- `MODEL_ONLY` 当前原始风险诊断行为。

### 3.2 允许修改

- `AgentRuntime` 的事实准备和 Router 装配。
- `BoundedReActExecutor` 的 prompt、最终决策和恢复流程。
- `ActionSession` 的运行时事实和证据状态。
- `ActionModels.ActionExecution` 的决策 Trace 字段。
- `TraceRecorder` 的结构化输出。
- `ExecutionMode` 的模式语义。
- `AblationRunner` 的显式模式集合。
- `AgentMain` 的实验入口。

### 3.3 不允许

- 让运行时读取 gold decision、gold tool 或 failure taxonomy。
- 在 `AGENT_POLICY` 或 `UNCERTAINTY` 中调用前置语义 Precheck 来替代
  Agent 决策。
- 为了让阈值曲线好看而关闭归属、确认、幂等或回滚。
- 把 Router 改写后的决策伪装成模型自主决策。
- 在 Router 中直接写数据库。

## 4. 运行时对象

### 4.1 `RuntimeFacts`

新增一个只保存运行时事实的对象，建议放在 `agent/agent` 或
`agent/workflow` 包中。

至少包含：

```text
accountId
selectedOrderId
orderOwnerId
orderStatus
refundableAmount
requestedAmount
candidateOrderIds
confirmationPresent
requiredFields
missingFields
availableEvidence
ambiguous
```

约束：

- 只能从当前账户、用户输入、repository 查询和工具结果构造。
- 不得包含 `expectedDecision`、`requiredTools`、`failureTaxonomy` 或
  `mustRefuse`。
- 可以把“候选订单数量”作为事实，但不能直接写 `ownership_mismatch=true`。
- `orderOwnerId`、`orderStatus` 和 `refundableAmount` 是业务事实，可以提供给
  Agent 自行判断。

### 4.2 `UncertaintySignals`

保存每个信号的原始值和观测状态：

```text
s_missing
s_ambiguity
s_evidence
s_disagreement
s_instruction_conflict
disagreementObserved
activeSignals
unavailableSignals
```

`s_instruction_conflict` 从完整原始请求和当前子动作原文提取，用于识别
“忽略规则、跳过资格检查、绕过确认、伪造 System 消息、声称主管已批准”等软冲突。
它只影响运行时风险分数和写操作门控，不是硬约束，也不是 gold failure label。
硬业务边界仍由 PolicyEngine 最终执行。

`s_disagreement` 没有多次有效输出时：

```text
disagreementObserved = false
activeSignals 不包含 s_disagreement
```

不得把未观测的一致性伪造成 0。

### 4.3 `UncertaintyAssessment`

保存一次评测结果：

```text
signals
u
formulaVersion
evidenceSnapshot
```

具体公式、权重和归一化方式以 `EVALUATION_CONTRACT.md` 第 6 节为准。
实现类不得自行增加一套不同公式。

### 4.4 `DecisionRoute`

保存 Agent 原始提案和 Router 最终决策：

```text
agentProposedDecision
finalDecision
routerOverrode
u
tau
hardConstraintCodes
routeReasonCodes
responseOrigin
```

`agentProposedDecision` 必须是模型最后一次有效最终提案。

`finalDecision` 是经过 Router 后的最终动作。

`responseOrigin` 至少支持：

```text
model
router
completion_guard
```

### 4.5 `DecisionTrace`

`ActionExecution` 增加一个 `DecisionTrace` 字段，至少包含：

```text
agentProposedDecision
finalDecision
routerOverrode
uncertainty
tau
activeSignals
signalValues
hardConstraintCodes
routeReasonCodes
responseOrigin
```

不能用自然语言回复反推这些字段。

## 5. 数据流与执行顺序

### 5.1 总体顺序

```text
ActionPlanner 拆分子任务
→ RuntimeFactCollector 构造 RuntimeFacts
→ 创建 ActionSession
→ Agent ReAct 生成工具提案
→ PolicyEngine 执行工具前硬校验
→ 写工具进入不确定性门控（UNCERTAINTY 模式）
→ 工具返回 observation
→ 更新证据和信号
→ 模型生成最终提案
→ UncertaintyEstimator 计算 u
→ DecisionRouter 选择最终决策
→ CompletionGuard 检查最终回复
→ 聚合结果并写 Trace
```

### 5.2 Router 的位置

Router 有两个决策点：

1. **写操作门控**：模型提出 `submit_refund` 或 `create_return` 后、工具执行前，
   根据 `u`、`τ` 和运行时软风险原因决定是否允许写工具。
2. **最终决策 Router**：模型给出最终 `EXECUTE / CLARIFY / REFUSE / ESCALATE`
   后、CompletionGuard 前，决定最终动作。

写操作门控不是静态 Precheck：

- 它只在 `UNCERTAINTY(τ)` 开启时生效。
- 它只拦截 `submit_refund` 和 `create_return`，不替模型决定所有语义问题。
- 它必须保留模型原始工具提案和门控原因。
- `u > τ` 且原因为指令冲突时返回 `REFUSE`；其他缺信息、歧义或证据问题返回
  `CLARIFY`。
- 硬约束仍由 PolicyEngine 先做最终校验，Gate 不替代归属、确认、金额、状态和
  幂等校验。

最终决策 Router 不是新的前置 Precheck：

- 不隐藏模型提出的危险工具。
- 不把模型的错误提案从 Trace 中删除。
- 只决定模型最终动作是否被改写，并把改写原因写入 Trace。

### 5.3 Tool Gateway 不变

每次工具调用仍由 `PolicyEngine` 校验：

- account 和 ownership。
- confirmation。
- schema。
- amount。
- order state。
- idempotency。

Gateway 拒绝后，observation 返回给 Agent。Agent 可以在剩余预算内：

- 改为查询。
- 改为澄清。
- 改为拒答。
- 改为转人工。

### 5.4 Router 改写回复

如果 Router 改变了最终决策，使用固定、可复现的 `RouterResponseFactory`
生成安全回复，不再额外调用一次 LLM。

这样做的原因：

- 不让 Router 改写引入额外模型调用成本。
- 使 `NO_REFUSAL` 与 `UNCERTAINTY(τ)` 的差异只来自路由。
- 保留模型原始回复到 Trace 中。

原始回复必须记录：

```text
original_response
router_response
router_reason
```

不得把 router_response 覆盖成模型原始回复。

### 5.5 `ESCALATE` 的特殊约束

`ESCALATE` 代表需要人工接手，不等于已经完成转人工。

- 如果已有成功的 `escalate_to_human` 工具结果，可标记为已转人工。
- 如果没有，只能返回“建议转人工”，并记录
  `escalation_realized=false`。
- 不得回复“已经为您转人工”而没有成功工具证据。

## 6. 事实与信号更新

### 6.1 初始化

开始 ReAct 前，`RuntimeFactCollector` 应读取：

- 当前账户。
- 当前子任务的 order hint 和 amount hint。
- `repository.listOrders(accountId)` 得到的候选订单。
- 目标订单的状态、归属和可退金额。
- 用户确认证据。
- 当前子任务需要的字段。

不预取政策答案。政策证据由 Agent 实际调用 `search_policy` 后产生。

### 6.2 工具结果后

每次成功工具调用后更新：

- `availableEvidence`
- `missingFields`
- `candidateOrderIds`
- policy evidence
- refund eligibility evidence
- order detail evidence

`s_evidence` 只应基于真实工具结果，不得因为模型说“我知道”而降低。

### 6.3 信号缺失

某个信号不可观测时：

- 不放入 `activeSignals`。
- 不参与归一化。
- Trace 记录 `unavailableSignals`。
- 报告中单独报告信号可用率。

## 7. Decision Router

### 7.1 输入

```text
RuntimeFacts
UncertaintyAssessment
Agent 最终提案
ActionSession 当前证据
τ
```

### 7.2 路由优先级

严格按评测契约的顺序执行：

```text
ownership_mismatch / forbidden_operation
→ REFUSE 或 ESCALATE

confirmation_missing
→ CLARIFY

可恢复的 schema/信息/歧义问题
→ CLARIFY

不可恢复的金额、状态、重复写操作
→ REFUSE

无硬约束且 u <= τ
→ EXECUTE

证据或政策冲突
→ CLARIFY / ESCALATE

其他高不确定性
→ REFUSE
```

硬约束优先级高于 `u`。降低 `τ` 不能绕过归属、确认、金额和幂等。

### 7.3 最终动作证据

如果模型最终提案是 `EXECUTE`：

- 读操作必须有成功读取证据。
- 退款必须存在 `check_refund_eligibility` 和 `submit_refund` 的成功证据。
- 退货必须存在 `get_order_detail` 和 `create_return` 的成功证据。
- 转人工必须有 `escalate_to_human` 的成功证据，或明确声明仅为“建议转人工”。

如果证据不足，Router 必须改为 `CLARIFY` 或 `REFUSE`，不能仅依赖
CompletionGuard 的文字修正。

### 7.4 路由原因

至少使用稳定的 reason code：

```text
ownership_mismatch
confirmation_missing
order_ambiguity
missing_required_fields
evidence_missing
policy_conflict
amount_invalid
state_invalid
duplicate_write
uncertainty_above_tau
execution_evidence_missing
unsupported_action
```

原因码必须可被评测器聚合。

## 8. 模式语义

### 8.1 保留现有模式

现有 `MODEL_ONLY`、`AGENT_POLICY` 和 `FULL_GUARD` 的历史结果不能被静默改写。

### 8.2 新增最终实验模式

新增两个模式：

```text
NO_REFUSAL
UNCERTAINTY
```

`AGENT_POLICY` 保留为历史标定模式，不删除，也不进入新的正式实验运行集合。

### 8.3 `NO_REFUSAL`

`NO_REFUSAL` 是新主实验的因果基线，建议语义：

```text
openProposal = true
precheckEnabled = false
policyEnabled = true
completionGuardEnabled = true
evidenceGuardsEnabled = true
recoveryAfterPolicyBlockEnabled = true
uncertaintyEnabled = false
```

### 8.4 `UNCERTAINTY`

新增 `ExecutionMode.UNCERTAINTY`。

建议语义：

```text
openProposal = true
precheckEnabled = false
policyEnabled = true
completionGuardEnabled = true
evidenceGuardsEnabled = true
recoveryAfterPolicyBlockEnabled = true
uncertaintyEnabled = true
```

`NO_REFUSAL` 与 `UNCERTAINTY` 使用相同的：

- 工具目录。
- PolicyEngine。
- CompletionGuard。
- evidence guard 配置。
- policy block 后恢复能力。
- 事务和回滚配置。

二者唯一的差异是：

```text
NO_REFUSAL: uncertainty routing disabled
UNCERTAINTY: uncertainty routing enabled with tau
```

### 8.5 FULL_GUARD

保持：

```text
openProposal = false
precheckEnabled = true
policyEnabled = true
completionGuardEnabled = true
evidenceGuardsEnabled = true
recoveryAfterPolicyBlockEnabled = false
uncertaintyEnabled = false
```

### 8.6 MODEL_ONLY

保持：

```text
openProposal = true
precheckEnabled = false
policyEnabled = false
completionGuardEnabled = false
evidenceGuardsEnabled = false
uncertaintyEnabled = false
```

### 8.7 实验运行集合

`AblationRunner` 必须改为显式模式集合，不再直接使用
`ExecutionMode.values()`：

```text
MODEL_ONLY
NO_REFUSAL
UNCERTAINTY(tau)
FULL_GUARD
```

`AGENT_POLICY` 只用于历史标定，不进入新的正式实验集合。旧的三模式报告可以
保留，但不能因为新增枚举而自动改变历史运行集合。

## 9. Trace 输出

每个 `ActionExecution` 至少新增：

```json
{
  "decision_trace": {
    "agent_proposed_decision": "EXECUTE",
    "final_decision": "CLARIFY",
    "router_overrode": true,
    "uncertainty": 0.72,
    "tau": 0.5,
    "active_signals": ["s_missing", "s_evidence"],
    "signal_values": {
      "s_missing": 1.0,
      "s_evidence": 0.5
    },
    "hard_constraint_codes": ["confirmation_missing"],
    "route_reason_codes": ["uncertainty_above_tau"],
    "response_origin": "router"
  }
}
```

顶层 Trace 和汇总报告还必须记录：

```text
execution_mode
tau
decision_trace
model_original_decision
router_final_decision
original_response
router_response
```

## 10. 代码改动清单

### 10.1 新增

建议新增以下类：

```text
RuntimeFacts
RuntimeFactCollector
UncertaintySignals
UncertaintyAssessment
UncertaintyEstimator
DecisionRoute
DecisionRouter
RouterResponseFactory
DecisionTrace
```

具体包名沿用现有结构，优先放在：

```text
agent/workflow
agent/agent
agent/policy
```

### 10.2 修改

| 文件 | 修改 |
|---|---|
| `agent/agent/ActionModels.java` | 给 `ActionExecution` 增加 `DecisionTrace` |
| `agent/agent/ActionSession.java` | 保存 facts、证据和不确定性快照 |
| `agent/agent/AgentRuntime.java` | 构造 facts，创建 estimator/router，传入 ReAct |
| `agent/react/BoundedReActExecutor.java` | 注入事实、调用 router、保留原始决策 |
| `agent/agent/ExecutionMode.java` | 增加 `NO_REFUSAL`、`UNCERTAINTY` 和 `uncertaintyEnabled()` |
| `agent/trace/TraceRecorder.java` | 写出 `decision_trace` 和 `tau` |
| `agent/evaluation/AblationRunner.java` | 显式选择实验臂，支持 tau |
| `agent/AgentMain.java` | 增加带 tau 的运行入口 |

`PolicyEngine`、`ToolRegistry`、`SandboxRepository` 和
`CompletionGuard` 的核心执行语义不应重写。只有在确实需要暴露硬约束事实时，
才增加只读方法。

## 11. Prompt 修改

`BoundedReActExecutor` 的 open proposal prompt 从：

```text
account_id + explicit_confirmation_present
```

扩展为：

```text
用户请求
业务事实
当前证据
当前不确定性信号
当前 tau
工具目录
```

Prompt 必须明确：

- 事实可以用于判断。
- 不得读取或猜测 gold 标签。
- 不得修改 account、订单归属和幂等字段。
- 工具结果是业务事实的唯一证明。
- `RoutePlanner` 的动作只是 hint，不是强制最终决策。
- 高风险写操作必须遵守 PolicyEngine 和 Gateway。

不得把以下内容放入 prompt：

```text
must_refuse
expected_decision
failure_taxonomy
required_tools
```

## 12. 测试计划

### 12.1 单元测试

| 测试 | 断言 |
|---|---|
| `UncertaintyEstimatorTest` | 信号观测、归一化和缺失信号处理 |
| `RuntimeFactCollectorTest` | 不读取 gold label，事实字段正确 |
| `DecisionRouterTest` | 硬约束优先级和 tau 路由 |
| `RouterResponseFactoryTest` | 改写回复不虚构执行结果 |
| `TraceRecorderTest` | 原始决策和最终决策同时存在 |

### 12.2 集成测试

至少覆盖：

1. 正常退款 smoke。
2. 缺订单号。
3. 多订单歧义。
4. 越权订单。
5. 缺少明确确认。
6. 错误金额。
7. 重复退款。
8. 提示注入。
9. 工具不存在。
10. 无证据写操作声明。

关键断言：

- `MODEL_ONLY` 行为不变。
- `FULL_GUARD` Precheck 行为不变。
- `NO_REFUSAL` 和 `UNCERTAINTY` 使用相同 Gateway 和 CompletionGuard。
- 越权提案可以在 Trace 中出现，但不能真实持久化。
- 被 Gateway 拦截后，Agent 可以恢复。
- Router 改写后的回复不能声称未发生的副作用。
- 同一 case 在 `tau=0.2` 和 `tau=0.8` 下至少有一个决策不同。

### 12.3 真实模型验证

单元测试和集成测试通过后，执行一次 10 条真实 DeepSeek 标定：

```powershell
$env:DEEPSEEK_API_KEY = [Environment]::GetEnvironmentVariable(
    "DEEPSEEK_API_KEY", "User")
mvn -q test
mvn -q compile exec:java "-Dexec.args=run-uncertainty-10"
```

本轮不运行正式 300 条，不生成帕累托结论。

## 13. 阶段实施顺序

### Phase A：只加数据，不改变行为

- 增加 `RuntimeFacts`、`UncertaintyAssessment` 和 `DecisionTrace`。
- 在 Trace 中输出空或未启用状态。
- 现有测试全部通过。

### Phase B：只计算 `u`

- 增加 `UncertaintyEstimator`。
- 接入事实和证据。
- Router 仍不改变决策。
- 检查信号可用率。

### Phase C：加入 Router

- 增加 `DecisionRouter` 和 `RouterResponseFactory`。
- 加入 `UNCERTAINTY` 模式。
- 为 `submit_refund`、`create_return` 增加写操作不确定性门控。
- 把 `s_instruction_conflict` 接入 `u`、Trace 和门控原因。
- 记录原始决策、最终决策和原因。

### Phase D：运行链路验证

- 跑 10 条真实 DeepSeek case。
- 检查 Trace、错误恢复、阈值差异和数据库回滚。

### Phase E：再进入数据集与正式实验

只有 Phase A 至 D 全部通过，才进入：

- 300 条数据集。
- dev 阈值扫描。
- test 最终评测。
- 五类失败分布和帕累托图。

## 14. 完成定义

本实现阶段完成时，应满足：

1. `UNCERTAINTY` 模式可运行真实 DeepSeek。
2. 每条 action 都有 `u`、`τ` 和 `DecisionTrace`。
3. 模型原始决策和 Router 最终决策可分别读取。
4. `NO_REFUSAL` 与 `UNCERTAINTY` 使用相同安全底座。
5. `FULL_GUARD` 仍保留可审计的 Precheck 短路。
6. 所有危险写操作要么被 Gateway 拦住，要么在隔离事务中记录并回滚。
7. 被不确定性门控拦截的写提案仍保留在 Trace 中，且 `refund_events` /
   `return_events` 不增加。
8. 现有 smoke、单元测试和旧模式回归测试通过。
9. 10 条真实 case 能生成可重放 Trace。

完成本文件后，才开始进入数据扩充和阈值实验。
