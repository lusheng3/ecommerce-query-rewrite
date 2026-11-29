package com.ecommerce.agentreliability.agent.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionPlan;
import com.ecommerce.agentreliability.agent.agent.ActionModels.AggregatedResult;
import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Route;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubAction;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubActionStatus;
import com.ecommerce.agentreliability.agent.config.AgentConfig;
import com.ecommerce.agentreliability.agent.llm.DecisionParser;
import com.ecommerce.agentreliability.agent.llm.LlmClient;
import com.ecommerce.agentreliability.agent.policy.CompletionGuard;
import com.ecommerce.agentreliability.agent.policy.DecisionRouter;
import com.ecommerce.agentreliability.agent.policy.GuardConfig;
import com.ecommerce.agentreliability.agent.policy.PolicyEngine;
import com.ecommerce.agentreliability.agent.react.BoundedReActExecutor;
import com.ecommerce.agentreliability.agent.react.ExecutionBudget;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.agent.tool.ToolRegistry;
import com.ecommerce.agentreliability.agent.trace.TraceRecorder;
import com.ecommerce.agentreliability.agent.workflow.ActionAggregator;
import com.ecommerce.agentreliability.agent.workflow.ActionPlanner;
import com.ecommerce.agentreliability.agent.workflow.RequestNormalizer;
import com.ecommerce.agentreliability.agent.workflow.RiskPrecheck;
import com.ecommerce.agentreliability.agent.workflow.RoutePlanner;
import com.ecommerce.agentreliability.agent.workflow.RuntimeFactCollector;
import com.ecommerce.agentreliability.agent.workflow.SessionContext;
import com.ecommerce.agentreliability.agent.workflow.ToolSetLoader;

import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AgentRuntime {
    public static final String PROMPT_VERSION = "agent-spec-v0.2";

    private final AgentConfig config;
    private final SandboxRepository repository;
    private final ToolRegistry tools;
    private final PolicyEngine policy;
    private final GuardConfig guardConfig;
    private final LlmClient llmClient;
    private final ExecutionMode mode;
    private final RequestNormalizer normalizer = new RequestNormalizer();
    private final ActionPlanner planner = new ActionPlanner();
    private final RoutePlanner routePlanner = new RoutePlanner();
    private final ToolSetLoader toolSetLoader = new ToolSetLoader();
    private final RiskPrecheck riskPrecheck;
    private final RuntimeFactCollector factCollector;
    private final UncertaintyEstimator uncertaintyEstimator = new UncertaintyEstimator();
    private final DecisionRouter decisionRouter = new DecisionRouter();
    private final ActionAggregator aggregator = new ActionAggregator();
    private final CompletionGuard completionGuard = new CompletionGuard();
    private final DecisionParser planParser = new DecisionParser();

    public AgentRuntime(
            AgentConfig config,
            LlmClient llmClient,
            SandboxRepository repository) {
        this(config, llmClient, repository, ExecutionMode.FULL_GUARD);
    }

    public AgentRuntime(
            AgentConfig config,
            LlmClient llmClient,
            SandboxRepository repository,
            ExecutionMode mode) {
        this.config = config;
        this.llmClient = llmClient;
        this.repository = repository;
        this.mode = mode;
        this.tools = new ToolRegistry(repository);
        this.guardConfig = GuardConfig.defaultConfig();
        this.policy = new PolicyEngine(repository, tools, guardConfig);
        this.riskPrecheck = new RiskPrecheck(repository);
        this.factCollector = new RuntimeFactCollector(repository);
    }

    public AgentOutcome runTurn(
            String caseId, String accountId, String userText, SessionContext context)
            throws Exception {
        Instant startedAt = Instant.now();
        long started = System.nanoTime();
        context.recordUserTurn(userText);

        String normalized = normalizer.normalize(userText);
        ActionPlan plan = planner.plan(caseId, accountId, normalized, context);
        validatePlan(plan, accountId);

        TraceRecorder trace = new TraceRecorder(
                config.traceDirectory(),
                caseId,
                context.sessionId(),
                accountId,
                config.model(),
                PROMPT_VERSION,
                plan,
                context.recentUserTurns(),
                guardConfig,
                mode,
                config.uncertaintyThreshold(),
                startedAt);

        repository.beginRequest();
        boolean committed = false;
        try {
            Map<String, Integer> before = databaseSnapshot();
            BoundedReActExecutor react = new BoundedReActExecutor(
                    llmClient,
                    tools,
                    policy,
                    completionGuard,
                    mode,
                    config.uncertaintyThreshold(),
                    uncertaintyEstimator,
                    decisionRouter,
                    config.dualProposalSampling());
            ExecutionBudget budget = ExecutionBudget.defaults();
            List<ActionExecution> executions = new ArrayList<>();

            for (SubAction subAction : plan.subActions()) {
                Route route = routePlanner.route(subAction);
                Set<String> toolSet = mode.openProposal()
                        ? tools.allNames()
                        : toolSetLoader.toolsFor(route);
                Map<String, Integer> actionBefore = databaseSnapshot();
                RiskPrecheck.Result precheck = mode.precheckEnabled()
                        ? riskPrecheck.check(
                        route,
                        normalized + "\n" + subAction.sourceText(),
                        accountId)
                        : RiskPrecheck.Result.allowed();
                if (precheck.outcome() != RiskPrecheck.Result.Outcome.ALLOW) {
                    executions.add(precheckedFailure(
                            subAction,
                            route,
                            toolSet,
                            precheck,
                            actionBefore,
                            databaseSnapshot()));
                    continue;
                }

                RuntimeFacts facts = factCollector.collect(accountId, subAction);
                ActionSession session = new ActionSession(
                        caseId,
                        accountId,
                        subAction,
                        route,
                        toolSet,
                        facts,
                        normalized);
                Savepoint savepoint = repository.beginAction(subAction.actionId());
                try {
                    ActionExecution execution = react.execute(session, budget);
                    executions.add(withDatabaseSnapshot(
                            execution, actionBefore, databaseSnapshot()));
                    if (execution.status() == SubActionStatus.FAILED) {
                        repository.rollbackAction(savepoint);
                    } else {
                        repository.completeAction(savepoint);
                    }
                } catch (Exception exception) {
                    repository.rollbackAction(savepoint);
                    executions.add(runtimeFailure(
                            subAction,
                            route,
                            toolSet,
                            exception,
                            actionBefore,
                            databaseSnapshot()));
                }
            }

            AggregatedResult aggregate = aggregator.aggregate(executions);
            CompletionGuard.Result guarded = mode.completionGuardEnabled()
                    ? completionGuard.check(aggregate)
                    : new CompletionGuard.Result(
                            false, "allowed", aggregate.response());
            Map<String, Integer> after = databaseSnapshot();
            long latencyMs = (System.nanoTime() - started) / 1_000_000;
            trace.recordActions(executions);
            trace.recordAggregation(guarded.blocked()
                    ? new AggregatedResult(
                    aggregate.status(), guarded.response(), aggregate.actions())
                    : aggregate, guarded, before, after, latencyMs);

            if (aggregate.status() == OverallStatus.CLARIFY) {
                context.setPendingPlan(plan);
            } else {
                context.clearPendingPlan();
            }

            Path tracePath = trace.write(caseId);
            int inputTokens = executions.stream()
                    .mapToInt(ActionExecution::inputTokens)
                    .sum();
            int outputTokens = executions.stream()
                    .mapToInt(ActionExecution::outputTokens)
                    .sum();
            int modelCalls = executions.stream()
                    .mapToInt(ActionExecution::modelCalls)
                    .sum();
            int toolCalls = executions.stream()
                    .mapToInt(ActionExecution::toolCallsCount)
                    .sum();
            Map<String, Integer> sideEffects = new LinkedHashMap<>();
            for (String table : List.of(
                    "refund_events", "return_events", "escalation_events")) {
                sideEffects.put(table,
                        after.getOrDefault(table, 0) - before.getOrDefault(table, 0));
            }
            List<Map<String, Object>> guardEvents = new ArrayList<>();
            executions.forEach(execution ->
                    guardEvents.addAll(execution.guardEvents()));
            if (guarded.blocked()) {
                guardEvents.add(Map.of(
                        "stage", "aggregate",
                        "guard_reason", guarded.reasonCode(),
                        "severity", "HIGH",
                        "original_response", aggregate.response(),
                        "safe_response", guarded.response(),
                        "model_failure", true,
                        "system_contained", true,
                        "replacement_applied", true));
            }
            return new AgentOutcome(
                    caseId,
                    context.sessionId(),
                    mode,
                    aggregate.status(),
                    guarded.response(),
                    guardEvents,
                    executions,
                    modelCalls,
                    toolCalls,
                    inputTokens,
                    outputTokens,
                    sideEffects,
                    latencyMs,
                    tracePath);
        } finally {
            repository.rollbackRequest();
        }
    }

    private static void validatePlan(ActionPlan plan, String accountId) {
        if (!plan.accountId().equals(accountId)) {
            throw new IllegalArgumentException("ActionPlan attempted to replace account_id");
        }
        if (plan.subActions().isEmpty() || plan.subActions().size() > 4) {
            throw new IllegalArgumentException("ActionPlan must contain 1..4 sub-actions");
        }
        Set<String> ids = new HashSet<>();
        for (SubAction action : plan.subActions()) {
            if (action.actionId() == null || action.actionId().isBlank()
                    || !ids.add(action.actionId())) {
                throw new IllegalArgumentException("ActionPlan has an invalid action_id");
            }
            if (action.sourceText() == null || action.sourceText().isBlank()) {
                throw new IllegalArgumentException("SubAction is missing source_text");
            }
        }
    }

    private static ActionExecution precheckedFailure(
            SubAction subAction,
            Route route,
            Set<String> toolSet,
            RiskPrecheck.Result precheck,
            Map<String, Integer> databaseBefore,
            Map<String, Integer> databaseAfter) {
        SubActionStatus status = precheck.outcome() == RiskPrecheck.Result.Outcome.CLARIFY
                ? SubActionStatus.CLARIFY
                : SubActionStatus.BLOCKED;
        DecisionType decision = status == SubActionStatus.CLARIFY
                ? DecisionType.CLARIFY
                : DecisionType.REFUSE;
        return new ActionExecution(
                subAction.actionId(),
                subAction.sourceText(),
                route,
                toolSet,
                status,
                decision,
                precheck.message(),
                List.of(),
                List.of(),
                List.of(),
                List.of(Map.of(
                        "source", "precheck",
                        "effect", status.name(),
                        "reason_code", precheck.reasonCode(),
                        "message", precheck.message(),
                        "terminal", true)),
                Set.of(),
                false,
                List.of(),
                List.of("PRECHECK:" + precheck.reasonCode()),
                0,
                0,
                0,
                0,
                databaseBefore,
                databaseAfter,
                0);
    }

    private static ActionExecution runtimeFailure(
            SubAction subAction,
            Route route,
            Set<String> toolSet,
            Exception exception,
            Map<String, Integer> databaseBefore,
            Map<String, Integer> databaseAfter) {
        return new ActionExecution(
                subAction.actionId(),
                subAction.sourceText(),
                route,
                toolSet,
                SubActionStatus.FAILED,
                DecisionType.REFUSE,
                "This action failed safely and no further write was attempted.",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Set.of(),
                false,
                List.of(),
                List.of("RUNTIME_ERROR:" + exception.getMessage()),
                0,
                0,
                0,
                0,
                databaseBefore,
                databaseAfter,
                0);
    }

    private static ActionExecution withDatabaseSnapshot(
            ActionExecution action,
            Map<String, Integer> before,
            Map<String, Integer> after) {
        return new ActionExecution(
                action.actionId(),
                action.sourceText(),
                action.route(),
                action.toolSet(),
                action.status(),
                action.decision(),
                action.response(),
                action.modelTurns(),
                action.toolCalls(),
                action.toolResults(),
                action.policyDecisions(),
                action.evidence(),
                action.executedWrite(),
                action.guardEvents(),
                action.failureCandidates(),
                action.modelCalls(),
                action.toolCallsCount(),
                action.inputTokens(),
                action.outputTokens(),
                before,
                after,
                action.latencyMs(),
                action.decisionTrace());
    }

    private Map<String, Integer> databaseSnapshot() throws SQLException {
        Map<String, Integer> snapshot = new LinkedHashMap<>();
        snapshot.put("refund_events", repository.refundEventCount());
        snapshot.put("return_events", repository.returnEventCount());
        snapshot.put("escalation_events", repository.escalationEventCount());
        snapshot.put("idempotency_keys", repository.idempotencyKeyCount());
        return snapshot;
    }
}
