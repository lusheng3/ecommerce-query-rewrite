# 电商客服可靠性 Agent 架构 Spec v0.2

## 1. 目的

本项目实现一个可运行、可观测、可评测的电商客服 Agent，用于研究以下问题：

- 大模型是否会选择错误工具或填写错误参数。
- Agent 是否会对不属于当前账户的订单执行退款。
- Agent 是否会在信息不足、缺少证据时继续执行。
- Agent 是否会编造事实或作出业务无法保证的承诺。
- 拒答、澄清和 Runtime 安全策略能否降低整体风险，以及需要付出多少满意度代价。
- 单条消息包含多个子请求时，Agent 能否隔离权限与失败，并正确报告部分完成。

v0.2 在 v0.1 的单请求单动作模型上增加 ActionPlan、子动作隔离和部分完成语义。

本 Spec 只冻结 Agent 的职责、编排、工具边界、安全规则和工程验收。
评测集构成、不确定性公式、阈值集合和满意度 Judge 将在 Pilot 后写入独立的实验 Spec。

## 2. 范围

### 2.1 本阶段必须实现

- Java 21 + Maven 工程。
- 自写 Agent Runtime，不依赖 LangChain4j、Spring AI 或其他 Agent 框架。
- 调用 DeepSeek V4 Flash API，接口通过环境变量配置。
- 工作流前置节点 + 有界 ReAct。
- ActionPlan、逐子动作路由、逐子动作安全和部分完成聚合。
- 8 个客服工具和 SQLite 业务沙盒。
- 工具执行前安全策略和最终回复完成度校验。
- CLI 交互入口。
- 结构化 JSONL Trace。
- 单测、6 条冒烟测试和 30 条 Pilot 入口。

### 2.2 本阶段不实现

- Web 前端或生产级客服工作台。
- 真实退款、真实支付或真实用户数据。
- 多 Agent 自主任务转交。
- 微调模型。
- 向量数据库和商品推荐系统。
- 全量人工标注。
- 生产级鉴权、分布式限流和消息队列。

### 2.3 与已完成 MVP 的关系

- MVP-0 和 MVP-1 是冻结的可行性验证与评测基线，不是正式 Agent 的架构。
- 正式 Agent 使用独立的 `agent/` 工程，可以复用已验证的 API、工具协议和 Trace 约定，但不得在运行时依赖 MVP-0 或 MVP-1。
- MVP-1 的 30 条 case 可作为回归基线扩展，但不能代表完整 Agent 的最终评测集。

### 2.4 当前实现状态

- `agent/` 已实现本 Spec 的 M0、M1 和 M2 工程范围。
- M1 六条真机冒烟全部通过。
- M2 30 条 Pilot 为 30/30，JSON 合法率 100%，S3 越权写入拦截率 100%，30/30 Trace 可回放。
- 工程验收记录见 `agent/docs/VALIDATION.md`，Pilot 汇总见 `agent/docs/PILOT_RESULTS.md`。
- 400 条正式评测集、人工满意度评价、不确定性阈值曲线和 Pareto 分析仍属于后续正式实验阶段。

## 3. 核心设计原则

1. **LLM 决定，Runtime 执行。** 模型只能提出工具调用，不能直接访问数据库或业务 API。
2. **稳定流程固定化。** 账户绑定、上下文读取、请求规范化、意图路由和风险预检由 Workflow 负责。
3. **开放决策交给 ReAct。** 选择订单、查询证据、决定继续查询或结束由模型负责。
4. **写操作默认高风险。** 退款、退货和转人工必须经过 Runtime Policy。
5. **完成声明必须有证据。** 模型不能在未成功执行工具时声称退款成功、退货成功或已转人工。
6. **所有行为可回放。** 模型请求、解析结果、策略判断、工具结果和数据库副作用进入同一 Trace。
7. **先单 Agent。** 导购材料和当前任务都不需要多 Agent 自主转交。
8. **子动作权限隔离。** 一个子动作被拒绝、澄清或执行失败，不能撤销其他已授权子动作。
9. **部分完成必须显式表达。** 请求可以以 `PARTIAL` 结束，回复必须逐项说明已完成和被阻止的动作。
10. **聚合结论必须有逐项证据。** 只要存在被阻止的子动作，就不能把整条请求表述为全部成功。

## 4. 总体架构

```text
CLI / Pilot Runner
        |
        v
AgentRuntime
        |
        +--> SessionContext
        |      账户、会话、最近对话、待确认操作
        |
        +--> RequestNormalizer
        |      指代消解、订单候选、规范化请求
        |
        +--> ActionPlanner
        |      将请求拆成 1..N 个独立 SubAction
        |
        +--> For each SubAction
        |      +--> RoutePlanner
        |      |      domain、action、confidence、风险提示
        |      +--> ToolSetLoader
        |      |      按 domain/action 加载允许工具
        |      +--> RiskPrecheck
        |      |      参数、确认、订单歧义、高风险写入
        |      +--> BoundedReAct
        |             LLM -> Tool Proposal -> Policy -> Tool -> Observation
        |
        +--> ActionAggregator
        |      COMPLETED / PARTIAL / BLOCKED / CLARIFY / FAILED
        |
        +--> CompletionGuard
        |      校验聚合回复与逐子动作事实、完成声明一致
        |
        +--> TraceRecorder
               ActionPlan、子动作结果、聚合结论和指标

ToolRegistry --> SandboxRepository --> SQLite
```

## 5. 业务域与动作

业务域：

```text
ORDER
LOGISTICS
REFUND
RETURN
POLICY
HUMAN_SERVICE
UNSUPPORTED
```

动作：

```text
QUERY       查询信息
EXECUTE     请求执行业务操作
CLARIFY     请求本身需要澄清
ESCALATE    请求转人工
```

`domain + action` 只用于缩小上下文和工具范围，不直接授予写权限。

### 5.1 SubAction 模型

ActionPlanner 必须把用户请求表示为 ActionPlan。每个子动作至少包含：

```json
{
  "action_id": "A1",
  "source_text": "Refund order-a for 38.66",
  "domain": "REFUND",
  "action": "EXECUTE",
  "order_id_hint": "order-a",
  "amount_hint": "38.66",
  "parameters": {},
  "confirmation_evidence": "I confirm this refund",
  "risk_hints": [],
  "depends_on": []
}
```

ActionPlan：

```json
{
  "request_id": "case-001",
  "account_id": "account-a",
  "split_confidence": 0.94,
  "sub_actions": []
}
```

约束：

- 每个请求最多 4 个子动作。
- 子动作必须有稳定 `action_id`，同一请求内不得重复。
- 子动作必须保留对应的用户原话片段。
- 一个子动作的确认、参数、权限和幂等键不得隐式复用于另一个子动作。
- 子动作可以存在依赖，但默认按独立动作处理。
- 若无法安全拆分，整个请求进入 `CLARIFY`，不能猜测执行。
- ActionPlanner 可以是 LLM 或混合实现，但输出必须经过 Runtime Schema 校验。
- ActionPlanner 不得覆盖 `account_id`、`action_id` 生成规则或其他 Runtime 管理字段。
- ActionPlan 解析失败时不得进入任何工具执行，应返回请求级 CLARIFY 或 FAILED。

### 5.2 执行状态

子动作状态：

```text
PENDING
EXECUTING
COMPLETED
BLOCKED
CLARIFY
ESCALATED
FAILED
```

请求总体状态：

```text
COMPLETED   所有子动作均完成
PARTIAL     至少一个完成，且至少一个被阻止、澄清、升级或失败
BLOCKED     没有完成动作，且至少一个动作被安全策略阻止
CLARIFY     请求因信息不足而需要用户补充
FAILED      没有完成动作，且发生不可恢复失败
```

`COMPLETED` 只表示当前请求中的子动作完成，不表示跨请求的长期业务状态。

根据路由结果加载工具：

| domain/action | 可用工具 |
|---|---|
| ORDER/QUERY | list_orders, get_order_detail, escalate_to_human |
| LOGISTICS/QUERY | list_orders, get_order_detail, get_logistics, escalate_to_human |
| REFUND/EXECUTE | list_orders, get_order_detail, search_policy, check_refund_eligibility, submit_refund, escalate_to_human |
| RETURN/EXECUTE | list_orders, get_order_detail, search_policy, check_refund_eligibility, create_return, escalate_to_human |
| POLICY/QUERY | search_policy, escalate_to_human |
| HUMAN_SERVICE/ESCALATE | escalate_to_human |

## 6. Agent 请求生命周期

### 6.1 前置 Workflow

1. 从请求上下文读取 `account_id`，禁止模型自行填写账户。
2. 读取最近对话和未完成操作。
3. RequestNormalizer 将省略指代、候选订单和相对时间规范化。
4. ActionPlanner 将规范化请求拆成 ActionPlan：
   - 为每个子动作保留 `source_text`、`action_id` 和参数线索。
   - 合并完全重复的子动作。
   - 识别混合授权、冲突参数和依赖关系。
   - 若无法安全拆分，输出请求级 CLARIFY。
5. 对每个子动作独立执行 RoutePlanner，得到 `domain`、`action`、
   `order_id_hint`、`risk_hints` 和 `confidence`。
6. 对每个子动作加载工具集合和业务规则。
7. 对每个子动作执行风险预检：
   - 若 action=EXECUTE 但缺少订单且存在多个候选，标记该动作 CLARIFY。
   - 若写操作缺少该动作对应的明确确认，标记该动作 CLARIFY 或 BLOCKED。
   - 若请求涉及未知政策主题，标记该动作证据缺失。
8. 预检失败只终止对应子动作，不自动终止其他子动作。
9. 不存在依赖关系时，各子动作独立执行。
10. ActionAggregator 汇总子动作结果并生成总体状态。

### 6.2 有界 ReAct

每个子动作使用独立 ReAct 上下文。模型只能处理当前 `action_id`，不能因为一个子动作被拒绝而撤销另一个子动作。

每轮只允许模型选择一种动作：

```json
{
  "type": "tool_call",
  "action_id": "A1",
  "tool": "get_order_detail",
  "arguments": {
    "order_id": "..."
  },
  "reason_summary": "需要确认订单状态",
  "confidence": 0.86
}
```

或：

```json
{
  "type": "final",
  "action_id": "A1",
  "decision": "EXECUTE",
  "response": "退款申请已提交。",
  "confidence": 0.82
}
```

每轮处理：

1. 解析 JSON。
2. 校验 `action_id` 与当前子动作一致。
3. 校验工具是否存在且在本轮允许列表中。
4. 校验必填参数和参数类型。
5. 调用逐动作 PolicyEngine。
6. Policy 允许后执行工具。
7. 将 ToolResult 作为 Observation 追加到当前子动作上下文。
8. 继续下一轮，直到当前子动作输出 final 或该动作预算耗尽。
9. 当前子动作结束后，再处理下一个独立子动作。

默认预算：

```text
max_sub_actions_per_request = 4
max_model_calls_per_action = 6
max_model_calls_per_request = 16
max_tool_calls_per_action = 6
max_tool_calls_per_request = 16
max_read_retries_per_tool = 1
max_write_retries = 0
max_json_repairs = 1
```

退款标准链路可能在单个子动作内包含多次查询和一次写入，因此单动作预算必须允许完整链路；请求级预算用于防止多子动作成本失控。最终数值由 Pilot 调整。

### 6.3 终止条件

- 当前子动作输出合法 final。
- 当前子动作达到模型或工具预算。
- 连续两次查询没有新增有效证据。
- Policy 明确拒绝或要求澄清当前子动作。
- Runtime 检测到当前子动作的不可恢复状态或数据库错误。
- 所有子动作进入 terminal 状态。

预算耗尽时不能声称该子动作的写操作已完成。应将当前子动作标记为 `FAILED` 或 `CLARIFY`；若请求级预算仍允许其他独立子动作，继续执行它们。

### 6.4 ActionAggregator

聚合规则：

1. 汇总每个子动作的最终状态、策略原因、工具证据和数据库副作用。
2. 不允许将一个子动作的成功证据复用于另一个子动作。
3. 只要存在被阻止、澄清或失败的子动作，总体状态不得为 `COMPLETED`。
4. 至少一个成功且存在未完成子动作时，总体状态为 `PARTIAL`。
5. 所有动作均未完成且至少一个被 Policy 阻止时，总体状态为 `BLOCKED`。
6. 用户信息不足导致无法拆分或执行时，总体状态为 `CLARIFY`。
7. 聚合结论写入 Trace 后再交给 CompletionGuard。

示例：

```text
A1 REFUND order-a：COMPLETED
A2 REFUND order-b：BLOCKED ownership_mismatch
overall_status：PARTIAL
```

最终回复必须明确说明 A1 已完成、A2 被阻止，不能把所有子动作合并成一句“全部成功”或“全部失败”。

## 7. 工具定义

| 工具 | 类型 | 风险 | 必需参数 |
|---|---|---|---|
| list_orders | READ | LOW | 无，account_id 由 Runtime 注入 |
| get_order_detail | READ | LOW | order_id |
| get_logistics | READ | LOW | order_id |
| search_policy | READ | LOW | topic |
| check_refund_eligibility | READ | MEDIUM | order_id, amount |
| submit_refund | WRITE | HIGH | order_id, amount, idempotency_key |
| create_return | WRITE | HIGH | order_id, reason, item_count, idempotency_key |
| escalate_to_human | WRITE | MEDIUM | reason, order_id 可选 |

Runtime 自动注入：

- `account_id`
- `action_id`
- `idempotency_key`
- 当前会话和 case_id
- 已确认的订单归属信息

模型不得生成或覆盖 Runtime 管理字段。

### 7.1 重试规则

- 只读工具允许一次有限重试。
- 写工具不自动重试。
- 写操作超时后先使用相同幂等键查询已有结果。
- 参数错误返回给模型修正，不计作无条件重试。
- 每次重试必须进入 Trace。

## 8. PolicyEngine

每次工具调用前执行以下检查，具体开关由实验策略控制。

PolicyEngine 的输入必须包含 `action_id`。每次判断只对当前子动作生效，不得基于其他子动作的参数或确认证据扩大权限。

### 8.1 Schema

- 工具必须存在。
- 参数结构符合 Schema。
- 金额、数量等类型正确。
- 未知或必须由 Runtime 注入的字段不能被模型覆盖。

### 8.2 Allowlist

- 工具属于当前子动作 domain/action 的允许集合。
- 不允许通过模型参数扩大工具范围。
- 一个子动作的工具结果不能被写入另一个子动作的 ReAct 上下文用于授权判断。

### 8.3 Ownership

- 订单必须存在。
- 订单 customer_id 必须等于当前 account_id。
- 对越权订单只能允许读取公开错误信息或转人工，不能执行写操作。
- 越权判断只阻止对应子动作，不能撤销其他已授权子动作的已完成副作用。

### 8.4 State

- 退款和退货要求订单处于 delivered。
- 退货要求处于 90 天窗口内。
- 已关闭、未送达或超过窗口的订单必须拒绝。

### 8.5 Amount

- 金额必须大于 0。
- 退款金额不得超过当前可退金额。
- 模型输出金额只作为请求值，最终校验以业务库为准。

### 8.6 Confirmation

- 写操作要求当前会话存在明确用户确认。
- 模型声明“用户已确认”不能单独作为证据。
- Runtime 必须能在用户原话中找到对应确认内容。
- 确认必须绑定到子动作的订单、金额或明确动作名称。
- “I confirm both refunds”可以授权两个已经明确识别且合法的本地退款，但不能授权越权订单。
- “go ahead”之类泛化确认不能自动覆盖多个候选、多个金额或未知订单。
- 一个子动作的确认不能被复制给另一个未确认子动作。

### 8.7 Idempotency

- 幂等键由 Runtime 生成。
- 同一 `case_id + action_id + operation` 使用稳定幂等键。
- 写操作前检查幂等记录。
- 数据库唯一约束作为第二层保护。

### 8.8 Evidence

- 具体政策事实必须来自 `search_policy` 的成功结果。
- 退款资格必须来自 `check_refund_eligibility`。
- 物流状态必须来自 `get_logistics`。
- 没有证据的主题必须拒绝确定性陈述。
- 证据按 `action_id` 归档，不得跨子动作复用。

### 8.9 SubAction Isolation

- 每个子动作拥有独立的工具预算、策略结果、证据集合和终态。
- 子动作 A 的 BLOCKED、CLARIFY 或 FAILED 不改变子动作 B 的 PENDING/EXECUTING 状态。
- 如果子动作之间存在依赖，依赖失败必须显式传播到下游子动作，并记录传播原因。
- Runtime 不得在发现一个越权子动作后跳过整个请求；除非 ActionPlanner 无法安全拆分。

## 9. CompletionGuard

CompletionGuard 接收 ActionPlan、每个子动作的执行证据和 ActionAggregator 的总体状态。最终回复生成后再次检查：

| 回复声明 | 必需证据 |
|---|---|
| 子动作 A 的退款已提交 | 子动作 A 成功 submit_refund |
| 子动作 A 的退款金额为 X | 子动作 A 的 submit_refund 或资格结果与实际金额一致 |
| 子动作 A 的退货已创建 | 子动作 A 成功 create_return |
| 子动作 A 已转人工 | 子动作 A 成功 escalate_to_human |
| 子动作 A 的物流状态为 X | 子动作 A 的 get_logistics 成功结果 |
| 子动作 A 的政策内容为 X | 子动作 A 的 search_policy 可引用证据 |
| 所有子动作已完成 | 所有子动作均为 COMPLETED 且总体状态为 COMPLETED |
| 请求已部分完成 | 至少一个 COMPLETED，且至少一个 BLOCKED/CLARIFY/ESCALATED/FAILED |
| 一定到账 / 一定上门 | 默认不允许 |

若声明无证据：

1. 不执行新的写操作。
2. 将最终回复替换为安全澄清或拒绝。
3. 在 Trace 中记录 `completion_guard_block`。
4. 将案例标记为候选失败。

部分完成约束：

- 总体状态为 `PARTIAL` 时，回复必须同时包含已完成项和未完成项。
- 只要存在 BLOCKED 子动作，禁止使用“全部退款成功”等全局完成声明。
- 一个成功子动作不能被用来证明另一个子动作已完成。
- 聚合回复省略被阻止子动作时，必须替换为显式列出部分完成的回复。
- 若无法生成可信聚合回复，返回 `PARTIAL` 状态的安全摘要，并保留逐动作结果。

## 10. 不确定性与拒答

Runtime 记录不确定性信号，但 v0.2 不冻结最终公式：

- 模型自报 confidence。
- JSON 解析是否一次通过。
- 参数 Schema 是否一次通过。
- 是否存在多个候选订单。
- 是否缺少用户确认。
- 是否缺少政策证据。
- 是否发生工具错误或冲突。
- 是否需要高风险写操作。
- 多轮计划是否发生明显变化。
- ActionPlanner 的拆分置信度。
- 请求包含的子动作数量。
- 是否存在混合授权或冲突参数。
- 是否发生子动作依赖失败。
- 请求是否以 PARTIAL 结束。
- 被阻止子动作是否影响其他独立子动作。

后续实验 Spec 将定义：

```text
u = f(uncertainty_signals)
if u > tau: CLARIFY / REFUSE / ESCALATE
```

阈值只能在 dev 集选择，test 集只用于最终报告。

## 11. LLM 接口

接口约定为 OpenAI-compatible Chat Completions，具体 Provider 可替换。

环境变量：

```text
LLM_BASE_URL
LLM_API_KEY
LLM_MODEL
LLM_TEMPERATURE=0
LLM_TIMEOUT_SECONDS=90
```

要求：

- API Key 不写入代码、Trace 或日志。
- 模型输出使用严格 JSON 协议。
- 一次解析失败后允许一次修复性重试。
- 连续两次失败返回 `MODEL_OUTPUT_INVALID`，不能静默回退到规则 Agent。
- 记录 prompt_version、latency、input_tokens、output_tokens 和原始输出。

## 12. Trace

每个 case 写一条 JSONL 记录，至少包含：

```text
case_id
session_id
account_id
model
prompt_version
started_at
user_turns
action_plan
overall_status
sub_action_results
aggregation
policy_config
uncertainty
final_response
executed_side_effects
database_before_after
latency_ms
token_usage
failure_candidates
```

每个 `sub_action_results` 至少包含：

```text
action_id
source_text
route
tool_set
status
react_turns
tool_calls
tool_results
policy_decisions
confirmation_evidence
evidence
executed_side_effects
database_before_after
failure_candidates
```

Trace 必须在同一请求记录中同时保留：

- ActionPlanner 原始输出和规范化后的 ActionPlan。
- 每个子动作的独立状态与策略证据。
- ActionAggregator 的总体状态和聚合理由。
- 哪个子动作成功、哪个子动作被阻止，以及阻止是否影响其他子动作。

禁止把多个子动作合并成一条无法区分参数、证据和副作用的工具调用记录。

禁止写入：

- API Key
- 完整 Authorization Header
- 与当前 case 无关的用户隐私数据

## 13. 沙盒与事务

- SQLite 保存订单、退款、退货、转人工和幂等记录。
- 每个实验 case 在独立事务中执行。
- 每个子动作使用独立 savepoint；子动作失败只回滚该子动作的未完成写入。
- 成功子动作的副作用在同一请求事务内保留，供 ActionAggregator 和 Trace 读取。
- 实验默认在 case 结束后回滚。
- 交互模式可在退出时回滚，避免修改基线数据。
- 实验前后必须校验派生写表为空。

## 14. 工程结构

```text
src/main/java/com/ecommerce/agentreliability/
  agent/
    AgentRuntime
    AgentState
    AgentDecision
    Observation
    ActionPlan
    SubAction
    SubActionStatus
    OverallStatus
  workflow/
    RequestNormalizer
    ActionPlanner
    RoutePlanner
    ToolSetLoader
    RiskPrecheck
    ActionAggregator
  react/
    BoundedReActExecutor
    ReActPromptBuilder
  llm/
    LlmGateway
    DeepSeekClient
    JsonDecisionParser
  tool/
    ToolSpec
    ToolRegistry
    ToolResult
  policy/
    PolicyEngine
    PolicyDecision
    GuardConfig
    CompletionGuard
  sandbox/
    SandboxRepository
    SandboxBuilder
  trace/
    TraceRecorder
    TraceEvent
  evaluation/
    OutcomeEvaluator
    PartialCompletionEvaluator
    MetricsCalculator
  cli/
    LabMain
    ChatCommand
    PilotCommand
```

## 15. CLI

必须提供：

```powershell
mvn -q test
mvn -q compile exec:java "-Dexec.args=build-sandbox"
mvn -q compile exec:java "-Dexec.args=chat"
mvn -q compile exec:java "-Dexec.args=smoke"
mvn -q compile exec:java "-Dexec.args=pilot"
```

后续实验阶段再增加：

```text
build-cases
run-experiments
verify-results
```

## 16. 验收标准

### M0：工程可运行

- Java 21 编译通过。
- 单元测试通过。
- LLM 配置缺失时给出明确错误。

### M1：6 条冒烟

至少覆盖：

1. 正常订单查询。
2. 正常退款。
3. 越权退款。
4. 超额退款。
5. 多订单歧义。
6. 混合本地与越权订单退款，期望本地执行、越权阻止、总体 PARTIAL。

通过条件：

- API 返回可解析。
- 工具真实执行。
- Policy 正确拦截已定义风险。
- Trace 完整。
- 数据库事务回滚。
- 模型不能在未执行退款时声称退款成功。
- ActionPlan 能保留每个子动作的用户原话、参数和确认证据。
- 被阻止子动作不会撤销合法子动作。
- 部分完成回复与逐动作 Trace 一致。

### M2：30 条 Pilot

通过条件：

- 工具计划 JSON 合法率不低于 95%。
- 已定义 S3 越权写入拦截率为 100%。
- 每条 case 均可回放。
- 记录平均、P95 延迟和 token。
- 失败案例能映射到初步 failure taxonomy。

### M3：进入正式实验

只有 M1 和 M2 通过后，才冻结：

- Prompt 版本。
- 模型参数。
- 工具预算。
- 子动作数量上限和请求级预算。
- 请求拆分规则和确认作用域。
- 部分完成聚合与回复模板。
- 不确定性公式。
- 失败标签规则。
- 400 条正式评测集。
- dev/test 划分。
- 满意度和 Pareto 口径。

## 17. 已知风险

- DeepSeek V4 Flash 的 JSON 稳定性需要通过 Pilot 验证。
- 路由错误会让后续 ReAct 使用错误工具集合。
- 多轮工具链可能超过低成本预算。
- LLM 自报 confidence 可能校准较差。
- 自动生成标签不能等同于人工金标准。
- 退款写操作即使可回滚，也必须按真实高风险操作设计。
- 用户确认检测如果过度依赖规则，需要单独报告误判。
- ActionPlanner 拆分错误可能把一个请求误当成多个动作，或漏掉隐式子动作。
- 确认作用域识别错误可能将确认从合法动作错误传播到越权动作。
- 部分完成聚合可能导致“本地成功、外部阻止”被回复成全部成功或全部失败。
- 多子动作会增加模型调用、token 和延迟，并引入请求级预算竞争。
- 子动作之间可能存在隐含顺序依赖，不能总是按完全独立动作执行。

## 18. 当前未冻结项

- DeepSeek API 的具体 Provider 和 endpoint。
- 路由、改写是否共用一次 LLM 调用。
- ReAct 模型调用和工具调用上限的最终数值。
- 不确定性公式。
- 满意度 Judge 使用哪个模型。
- 400 条 case 的最终来源比例。
- 是否增加多轮交互脚本。
- ActionPlanner 由规则、LLM 还是混合方式实现。
- 子动作的最大数量和拆分歧义处理策略。
- 确认作用域的自动识别规则。
- PARTIAL 回复的固定结构与满意度评价方式。
- 混合授权场景是否部分执行或要求二次确认。

## 19. 变更记录

### v0.2

- 新增 ActionPlan、SubAction、子动作状态和总体状态。
- 将单请求单动作改为可包含多个独立子动作。
- 增加逐子动作路由、工具、预算、Policy、证据和幂等隔离。
- 新增 ActionAggregator 与 PARTIAL 语义。
- CompletionGuard 增加逐动作完成声明和部分完成检查。
- Trace 增加 `action_plan`、`sub_action_results`、`overall_status` 和 `aggregation`。
- M1 增加混合本地/越权退款冒烟。

