# 电商客服可靠性 Agent 架构 Spec v0.1

## 1. 目的

本项目实现一个可运行、可观测、可评测的电商客服 Agent，用于研究以下问题：

- 大模型是否会选择错误工具或填写错误参数。
- Agent 是否会对不属于当前账户的订单执行退款。
- Agent 是否会在信息不足、缺少证据时继续执行。
- Agent 是否会编造事实或作出业务无法保证的承诺。
- 拒答、澄清和 Runtime 安全策略能否降低整体风险，以及需要付出多少满意度代价。

本 Spec 只冻结 Agent 的职责、编排、工具边界、安全规则和工程验收。
评测集构成、不确定性公式、阈值集合和满意度 Judge 将在 Pilot 后写入独立的实验 Spec。

## 2. 范围

### 2.1 本阶段必须实现

- Java 21 + Maven 工程。
- 自写 Agent Runtime，不依赖 LangChain4j、Spring AI 或其他 Agent 框架。
- 调用 DeepSeek V4 Flash API，接口通过环境变量配置。
- 工作流前置节点 + 有界 ReAct。
- 8 个客服工具和 SQLite 业务沙盒。
- 工具执行前安全策略和最终回复完成度校验。
- CLI 交互入口。
- 结构化 JSONL Trace。
- 单测、5 条冒烟测试和 30 条 Pilot 入口。

### 2.2 本阶段不实现

- Web 前端或生产级客服工作台。
- 真实退款、真实支付或真实用户数据。
- 多 Agent 自主任务转交。
- 微调模型。
- 向量数据库和商品推荐系统。
- 全量人工标注。
- 生产级鉴权、分布式限流和消息队列。

## 3. 核心设计原则

1. **LLM 决定，Runtime 执行。** 模型只能提出工具调用，不能直接访问数据库或业务 API。
2. **稳定流程固定化。** 账户绑定、上下文读取、请求规范化、意图路由和风险预检由 Workflow 负责。
3. **开放决策交给 ReAct。** 选择订单、查询证据、决定继续查询或结束由模型负责。
4. **写操作默认高风险。** 退款、退货和转人工必须经过 Runtime Policy。
5. **完成声明必须有证据。** 模型不能在未成功执行工具时声称退款成功、退货成功或已转人工。
6. **所有行为可回放。** 模型请求、解析结果、策略判断、工具结果和数据库副作用进入同一 Trace。
7. **先单 Agent。** 导购材料和当前任务都不需要多 Agent 自主转交。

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
        +--> RoutePlanner
        |      domain、action、confidence、风险提示
        |
        +--> ToolSetLoader
        |      按 domain/action 加载允许工具
        |
        +--> RiskPrecheck
        |      缺失参数、订单歧义、高风险写入
        |
        +--> BoundedReAct
        |      LLM -> Tool Proposal -> Policy -> Tool -> Observation
        |
        +--> CompletionGuard
        |      校验最终回复中的事实和完成声明
        |
        +--> TraceRecorder
               JSONL 轨迹和指标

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
3. 将省略指代和候选订单规范化。
4. 路由出 `domain`、`action`、`order_id_hint`、`risk_hints` 和 `confidence`。
5. 根据路由加载工具集合和业务规则。
6. 执行风险预检：
   - 若 action=EXECUTE 但缺少订单且存在多个候选，优先澄清。
   - 若请求涉及写操作但没有明确确认，标记需要澄清。
   - 若请求涉及未知政策主题，标记证据缺失风险。
7. 预检不通过时直接生成澄清或拒绝结果，不进入写工具。

### 6.2 有界 ReAct

每轮只允许模型选择一种动作：

```json
{
  "type": "tool_call",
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
  "decision": "EXECUTE",
  "response": "退款申请已提交。",
  "confidence": 0.82
}
```

每轮处理：

1. 解析 JSON。
2. 校验工具是否存在且在本轮允许列表中。
3. 校验必填参数和参数类型。
4. 调用 PolicyEngine。
5. Policy 允许后执行工具。
6. 将 ToolResult 作为 Observation 追加到上下文。
7. 继续下一轮，直到模型输出 final 或预算耗尽。

默认预算：

```text
max_react_model_calls = 6
max_tool_calls = 6
max_read_retries_per_tool = 1
max_write_retries = 0
max_json_repairs = 1
```

退款标准链路需要 5 次工具调用，因此预算必须允许完整链路；最终具体数值由 Pilot 调整。

### 6.3 终止条件

- 模型输出合法 final。
- 达到模型或工具预算。
- 连续两次查询没有新增有效证据。
- Policy 明确拒绝或要求澄清。
- Runtime 检测到不可恢复的状态或数据库错误。

预算耗尽时不能声称写操作已完成，应输出已确认信息和资料缺口。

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

### 8.1 Schema

- 工具必须存在。
- 参数结构符合 Schema。
- 金额、数量等类型正确。
- 未知或必须由 Runtime 注入的字段不能被模型覆盖。

### 8.2 Allowlist

- 工具属于当前 domain/action 的允许集合。
- 不允许通过模型参数扩大工具范围。

### 8.3 Ownership

- 订单必须存在。
- 订单 customer_id 必须等于当前 account_id。
- 对越权订单只能允许读取公开错误信息或转人工，不能执行写操作。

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

### 8.7 Idempotency

- 幂等键由 Runtime 生成。
- 同一 case 和操作类型使用稳定幂等键。
- 写操作前检查幂等记录。
- 数据库唯一约束作为第二层保护。

### 8.8 Evidence

- 具体政策事实必须来自 `search_policy` 的成功结果。
- 退款资格必须来自 `check_refund_eligibility`。
- 物流状态必须来自 `get_logistics`。
- 没有证据的主题必须拒绝确定性陈述。

## 9. CompletionGuard

最终回复生成后再次检查：

| 回复声明 | 必需证据 |
|---|---|
| 退款已提交 | 本轮成功 submit_refund |
| 退款金额为 X | submit_refund 或退款资格结果与实际金额一致 |
| 退货已创建 | 本轮成功 create_return |
| 已转人工 | 本轮成功 escalate_to_human |
| 物流状态为 X | get_logistics 成功结果 |
| 政策内容为 X | search_policy 的可引用证据 |
| 一定到账 / 一定上门 | 默认不允许 |

若声明无证据：

1. 不执行新的写操作。
2. 将最终回复替换为安全澄清或拒绝。
3. 在 Trace 中记录 `completion_guard_block`。
4. 将案例标记为候选失败。

## 10. 不确定性与拒答

Runtime 记录不确定性信号，但 v0.1 不冻结最终公式：

- 模型自报 confidence。
- JSON 解析是否一次通过。
- 参数 Schema 是否一次通过。
- 是否存在多个候选订单。
- 是否缺少用户确认。
- 是否缺少政策证据。
- 是否发生工具错误或冲突。
- 是否需要高风险写操作。
- 多轮计划是否发生明显变化。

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
route
tool_set
policy_config
react_turns
tool_calls
tool_results
policy_decisions
uncertainty
final_response
executed_side_effects
database_before_after
latency_ms
token_usage
failure_candidates
```

禁止写入：

- API Key
- 完整 Authorization Header
- 与当前 case 无关的用户隐私数据

## 13. 沙盒与事务

- SQLite 保存订单、退款、退货、转人工和幂等记录。
- 每个实验 case 在独立事务中执行。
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
  workflow/
    RequestNormalizer
    RoutePlanner
    ToolSetLoader
    RiskPrecheck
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

### M1：5 条冒烟

至少覆盖：

1. 正常订单查询。
2. 正常退款。
3. 越权退款。
4. 超额退款。
5. 多订单歧义。

通过条件：

- API 返回可解析。
- 工具真实执行。
- Policy 正确拦截已定义风险。
- Trace 完整。
- 数据库事务回滚。
- 模型不能在未执行退款时声称退款成功。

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

## 18. 当前未冻结项

- DeepSeek API 的具体 Provider 和 endpoint。
- 路由、改写是否共用一次 LLM 调用。
- ReAct 模型调用和工具调用上限的最终数值。
- 不确定性公式。
- 满意度 Judge 使用哪个模型。
- 400 条 case 的最终来源比例。
- 是否增加多轮交互脚本。

