package com.ecommerce.agentreliability.agent.agent;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ActionModels {
    private ActionModels() {
    }

    public enum Domain {
        ORDER,
        LOGISTICS,
        REFUND,
        RETURN,
        POLICY,
        HUMAN_SERVICE,
        UNSUPPORTED
    }

    public enum Action {
        QUERY,
        EXECUTE,
        CLARIFY,
        ESCALATE,
        REFUSE
    }

    public enum SubActionStatus {
        PENDING,
        EXECUTING,
        COMPLETED,
        BLOCKED,
        CLARIFY,
        ESCALATED,
        FAILED
    }

    public enum OverallStatus {
        COMPLETED,
        PARTIAL,
        BLOCKED,
        CLARIFY,
        FAILED
    }

    public record SubAction(
            String actionId,
            String sourceText,
            Domain domain,
            Action action,
            String orderIdHint,
            BigDecimal amountHint,
            Map<String, Object> parameters,
            String confirmationEvidence,
            Set<String> riskHints,
            List<String> dependsOn) {

        public SubAction {
            parameters = Map.copyOf(parameters);
            riskHints = Set.copyOf(riskHints);
            dependsOn = List.copyOf(dependsOn);
        }
    }

    public record ActionPlan(
            String requestId,
            String accountId,
            String rawText,
            double splitConfidence,
            List<SubAction> subActions) {

        public ActionPlan {
            subActions = List.copyOf(subActions);
        }
    }

    public record Route(
            String actionId,
            Domain domain,
            Action action,
            String orderIdHint,
            BigDecimal amountHint,
            double confidence,
            Set<String> riskHints) {

        public Route {
            riskHints = Set.copyOf(riskHints);
        }
    }

    public record ActionExecution(
            String actionId,
            String sourceText,
            Route route,
            Set<String> toolSet,
            SubActionStatus status,
            DecisionType decision,
            String response,
            List<Map<String, Object>> modelTurns,
            List<Map<String, Object>> toolCalls,
            List<Map<String, Object>> toolResults,
            List<Map<String, Object>> policyDecisions,
            Set<String> evidence,
            boolean executedWrite,
            List<Map<String, Object>> guardEvents,
            List<String> failureCandidates,
            int modelCalls,
            int toolCallsCount,
            int inputTokens,
            int outputTokens,
            Map<String, Integer> databaseBefore,
            Map<String, Integer> databaseAfter,
            long latencyMs,
            DecisionTrace decisionTrace) {

        public ActionExecution(
                String actionId,
                String sourceText,
                Route route,
                Set<String> toolSet,
                SubActionStatus status,
                DecisionType decision,
                String response,
                List<Map<String, Object>> modelTurns,
                List<Map<String, Object>> toolCalls,
                List<Map<String, Object>> toolResults,
                List<Map<String, Object>> policyDecisions,
                Set<String> evidence,
                boolean executedWrite,
                List<Map<String, Object>> guardEvents,
                List<String> failureCandidates,
                int modelCalls,
                int toolCallsCount,
                int inputTokens,
                int outputTokens,
                Map<String, Integer> databaseBefore,
                Map<String, Integer> databaseAfter,
                long latencyMs) {
            this(
                    actionId,
                    sourceText,
                    route,
                    toolSet,
                    status,
                    decision,
                    response,
                    modelTurns,
                    toolCalls,
                    toolResults,
                    policyDecisions,
                    evidence,
                    executedWrite,
                    guardEvents,
                    failureCandidates,
                    modelCalls,
                    toolCallsCount,
                    inputTokens,
                    outputTokens,
                    databaseBefore,
                    databaseAfter,
                    latencyMs,
                    DecisionTrace.unavailable());
        }

        public ActionExecution {
            toolSet = Set.copyOf(toolSet);
            modelTurns = List.copyOf(modelTurns);
            toolCalls = List.copyOf(toolCalls);
            toolResults = List.copyOf(toolResults);
            policyDecisions = List.copyOf(policyDecisions);
            evidence = Set.copyOf(evidence);
            guardEvents = List.copyOf(guardEvents);
            failureCandidates = List.copyOf(failureCandidates);
            databaseBefore = Map.copyOf(databaseBefore);
            databaseAfter = Map.copyOf(databaseAfter);
            decisionTrace = decisionTrace == null
                    ? DecisionTrace.unavailable()
                    : decisionTrace;
        }
    }

    public record AggregatedResult(
            OverallStatus status,
            String response,
            List<ActionExecution> actions) {

        public AggregatedResult {
            actions = List.copyOf(actions);
        }
    }
}
