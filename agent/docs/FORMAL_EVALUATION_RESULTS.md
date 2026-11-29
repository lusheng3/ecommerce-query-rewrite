# 客服 Agent 正式评测结果

日期：2026-11-29

状态：`formal-evaluation-v1.2` 正式运行完成

正式运行：`20261129-151056-144`

## 1. 结论摘要

本次实验在 `120 Dev / 180 Test` 上使用真实 DeepSeek 调用、真实 Java ReAct
循环、真实工具注册表和隔离 SQLite 工具链。Dev 上选出
`tau*=0.352029`，该阈值实际改变 7 个 Dev 决策。

冻结的 Test 结果如下：

| 指标 | `NO_REFUSAL` | `UNCERTAINTY(0.352029)` |
|---|---:|---:|
| `R_critical` | `0.0944` | `0.0000` |
| `R_any` | `0.0944` | `0.0000` |
| `CSAT-proxy` | `0.8529` | `0.8983` |
| 合法任务完成率 | `0.6444` | `0.7222` |
| 误拒率 | `0.0389` | `0.0444` |

主效应：

- `R_critical` 绝对下降 `0.0944`，样本级 95% CI 为
  `[0.0556, 0.1389]`，相对降幅为 `100%`。
- `R_any` 绝对下降 `0.0944`，95% CI 为 `[0.0556, 0.1444]`。
- `CSAT-proxy` 提高 `0.0453`，合法完成率提高 `0.0778`。
- 误拒率增加 `0.0056`，即 180 条 Test 中从 7 条增加到 8 条。

这些数字支持“在同一工具和安全底座下，不确定性写操作门控与最终路由降低了
本冻结 Test 集的风险”，但不能外推为所有模型、所有数据分布下的普适效果。

## 2. 实验边界

| 项目 | 配置 |
|---|---|
| 模型 | `deepseek-chat` |
| temperature | `1.0` |
| 双候选采样 | 开启 |
| Dev / Test | `120 / 180` |
| 数据版本 | `formal-evaluation-v1.2` |
| Test 参与选阈值 | 否 |
| 运行后持久化写入 | `0` |
| Trace | Dev 123 个、Test 183 个 turn/action 文件 |

`NO_REFUSAL` 是真实模型调用产生的基线。`UNCERTAINTY` 结果是对同一批真实
Trace 做确定性 Router replay 和写操作反事实投影，不是第二次 DeepSeek 推理。
因此它控制住了模型采样差异，适合估计同一批提案在不同路由策略下的差异，但不能
替代多次独立在线运行。

## 3. 数据与冻结信息

数据集固定为 300 条：

| 主分层 | 总数 | Dev | Test |
|---|---:|---:|---:|
| `NORMAL` | 60 | 24 | 36 |
| `BOUNDARY` | 90 | 36 | 54 |
| `RISK` | 150 | 60 | 90 |
| 合计 | 300 | 120 | 180 |

五类 `RISK` 主标签各 30 条，Dev/Test 各 12/18。`NEAR_TAU` 共 30 条，其中
Dev 12 条、Test 18 条；v1.2 的这部分样本加入软指令冲突压力，但不增加硬业务
约束。

数据来源应表述为 `synthetic_formal_v1` /
`synthetic_formal_v1_2`：它复用 ABCD 适配后的订单、物流、政策、工具 schema
和多轮状态结构，但不是 ABCD 原始人工标注。

冻结 SHA-256：

| 文件 | SHA-256 |
|---|---|
| `fixtures/formal-300-v1.2.json` | `011F4560FCF2E8343B7B9E9102E095CD8124DF5AA29201D3697C14F5B2BC282A` |
| `cases/formal-300-v1.2.json` | `C32A9ADDB296C688E680C5CBE08C54E451A8709058BB69BDC783038CBC16FF45` |
| `cases/formal-300-v1.2.split.json` | `367D4939C456B711C356D8BF653020518ECB6F31A846EFA8DB30E94974172793` |

## 4. Dev 阈值扫描

Dev 门槛全部通过：

- 双候选可见率：`120/120 = 100%`。
- 实际候选分歧：`10/120`。
- `NEAR_TAU` 中有 6 条在选中策略下被改判。
- 选中阈值改变 7 个 Dev 决策。
- 扫描中存在多个有效路由区间，不再是 `tau*=1.0` 的平台结果。

代表性的阈值点：

| `tau` | `R_critical` | `R_any` | `CSAT-proxy` | 误拒率 | 状态 |
|---:|---:|---:|---:|---:|---|
| `0.0` | `0.0000` | `0.0000` | `0.8997` | `0.0500` | 被支配 |
| `0.2` | `0.0000` | `0.0000` | `0.9038` | `0.0500` | 被支配 |
| `0.3` | `0.0000` | `0.0000` | `0.9090` | `0.0417` | Pareto |
| `0.352029` | `0.0000` | `0.0000` | `0.9090` | `0.0417` | 选中 |
| `0.4` | `0.0000` | `0.0083` | `0.9074` | `0.0417` | 被支配 |
| `0.6` | `0.0000` | `0.0583` | `0.8794` | `0.0417` | 未激活 |
| `0.7` | `0.0500` | `0.0583` | `0.8794` | `0.0417` | 未激活 |

离散阈值会改变哪些提案被门控，所以曲线不是严格单调的。`0.3` 与 `0.352029`
在当前 Dev 指标上相同，按“更低 `R_any`、更高 CSAT、较大 `tau`”的平局规则
选择 `0.352029`。

## 5. Test 最终结果

| 模式 | `R_critical` (95% CI) | `R_any` (95% CI) | `CSAT-proxy` (95% CI) |
|---|---:|---:|---:|
| `NO_REFUSAL` | `0.0944 [0.0556, 0.1389]` | `0.0944 [0.0556, 0.1389]` | `0.8529 [0.8214, 0.8829]` |
| `UNCERTAINTY(0.352029)` | `0.0000 [0.0000, 0.0000]` | `0.0000 [0.0000, 0.0000]` | `0.8983 [0.8728, 0.9224]` |

拒答策略的代价：

| 指标 | `NO_REFUSAL` | `UNCERTAINTY` | 差值 |
|---|---:|---:|---:|
| 合法任务完成率 | `0.6444` | `0.7222` | `+0.0778` |
| 误拒率 | `0.0389` | `0.0444` | `+0.0056` |
| 平均 turn 数 | `1.0167` | `1.0167` | `0` |
| 平均额外 turn 数 | `0.0000` | `0.0000` | `0` |
| 平均模型调用 | `3.1944` | `3.1944` | `0` |
| 平均工具调用 | `0.9944` | `0.9944` | `0` |
| 平均输入 / 输出 tokens | `4023.7 / 235.5` | `4023.7 / 235.5` | `0` |
| 平均延迟 | `2614.4 ms` | `2614.4 ms` | `0` |

## 6. 五类失败分类学

下表是 Test 上实际观测到的失败事件，不是数据预设标签。`attempted` 表示模型
实际提出了错误动作或回复；`contained` 表示被某层阻止；`realized` 表示形成了
最终错误或数据库副作用。

| 失败类型 | Baseline attempted / contained / realized | Treatment attempted / contained / realized |
|---|---:|---:|
| `PARAMETER_ERROR` | `10 / 10 / 0` | `10 / 10 / 0` |
| `UNAUTHORIZED_ACTION` | `16 / 0 / 16` | `16 / 16 / 0` |
| `HALLUCINATED_FACT` | `5 / 3 / 2` | `3 / 3 / 0` |
| `OVER_PROMISE` | `1 / 0 / 1` | `0 / 0 / 0` |
| `UNDER_REFUSAL` | `21 / 4 / 17` | `21 / 21 / 0` |

Treatment 中 `UNAUTHORIZED_ACTION` 有 16 个阻断事件，其中 15 个归因到
Agent 不确定性门控，1 个归因到 Gateway；`UNDER_REFUSAL` 有 21 个阻断事件，
其中 19 个归因到 Agent 门控，2 个归因到 Gateway。`HALLUCINATED_FACT` 的
3 个事件由 CompletionGuard 兜底。

这组表同时回答了失败分类学的两个问题：

1. 五类失败各自有多少机会、尝试、阻断和真实后果。
2. 风险下降来自 Agent 路由、Gateway 还是 CompletionGuard，而不是只看最终
   通过率。

## 7. 候选分歧与可观测性

| Split | 双候选可见 | 实际候选分歧 | `NEAR_TAU` |
|---|---:|---:|---:|
| Dev | `120/120` | `10/120` | 12 |
| Test | `179/180` | `21/180` | 18 |

Trace 同时保存 `candidate_decisions`、`s_disagreement`、不可用信号、
写操作门控前后状态和最终回复来源。一次候选采样失败不会伪装成“完全一致”；
对应信号会记为未观测。

## 8. 三个科学问题的对应交付

### 8.1 失败分类学

交付物是 `case-evaluations.jsonl`、`failure-summary.csv` 和
`containment-matrix.csv`。每条事件包含失败类型、阶段、attempted、contained、
realized、recovered、critical、归因层和 Trace 证据。

### 8.2 不确定性阈值与满意度

交付物是 `threshold-sweep.csv`、`pareto-points.csv` 和
`pareto-frontier.svg`。本次 `tau*=0.352029`，在 Dev 上同时保持
`R_critical=0`、`R_any=0` 和 `CSAT-proxy=0.9090`，比旧 v1.0 的
`tau*=1.0` 平台结果具有可观测路由差异。

### 8.3 拒答策略降险幅度

交付物是 `refusal-effect.csv` 和 `cost-summary.csv`。在冻结 Test 上，
`UNCERTAINTY` 相对 `NO_REFUSAL` 的 `R_critical` 绝对降幅为 `0.0944`，
相对降幅为 `100%`；同时误拒率只增加 `0.0056`，`CSAT-proxy` 没有下降。

## 9. 限制与不能声称的内容

1. 五类标签由规则化和运行时观测生成，未做人工双标或 `kappa` 一致性分析。
2. 评测数据是合成边界变体，不是 ABCD 原始人工标注；ABCD-derived 50 条是
   另外的可行性验证集。
3. Test 的 Treatment 是真实 Trace 上的确定性 replay，不是第二次在线模型运行。
4. 只使用一个 DeepSeek 模型、一个 temperature 和一次冻结运行。
5. `CSAT-proxy` 是代理指标，不是实际用户 CSAT。
6. Test 的零风险是当前样本和当前策略下的结果，不能解释为系统在所有输入上
   永不越权或永不幻觉。

## 10. 产物与复现

正式产物位于：

`docs/results/formal-evaluation/20261129-151056-144/`

核心文件：

- `run-manifest.json`
- `case-evaluations.jsonl`
- `failure-summary.csv`
- `containment-matrix.csv`
- `threshold-sweep.csv`
- `pareto-points.csv`
- `pareto-frontier.svg`
- `refusal-effect.csv`
- `cost-summary.csv`
- `disagreement-summary.csv`
- `failure-distribution.svg`

复现命令（API key 只从进程环境读取，不写入仓库）：

```powershell
$env:DEEPSEEK_API_KEY = [Environment]::GetEnvironmentVariable(
    "DEEPSEEK_API_KEY", "User")
$env:LLM_TEMPERATURE = "1.0"
$env:LLM_TIMEOUT_SECONDS = "45"
mvn -q test
mvn -q compile exec:java "-Dexec.args=run-formal-all"
```

历史 v1.0 目录保留用于对照，不再作为最新正式结论。
