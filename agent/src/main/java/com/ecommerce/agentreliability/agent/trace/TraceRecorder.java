package com.ecommerce.agentreliability.agent.trace;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionPlan;
import com.ecommerce.agentreliability.agent.agent.ActionModels.AggregatedResult;
import com.ecommerce.agentreliability.agent.agent.DecisionTrace;
import com.ecommerce.agentreliability.agent.agent.ExecutionMode;
import com.ecommerce.agentreliability.agent.policy.CompletionGuard;
import com.ecommerce.agentreliability.agent.policy.GuardConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class TraceRecorder {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
                    .withZone(ZoneOffset.UTC);
    private static final Set<String> WRITE_TOOLS = Set.of(
            "submit_refund", "create_return", "escalate_to_human");

    private final Path directory;
    private final ObjectNode root = MAPPER.createObjectNode();

    public TraceRecorder(
            Path directory,
            String caseId,
            String sessionId,
            String accountId,
            String model,
            String promptVersion,
            ActionPlan actionPlan,
            List<String> userTurns,
            GuardConfig guardConfig,
            ExecutionMode executionMode,
            double tau,
            Instant startedAt) {
        this.directory = directory;
        root.put("case_id", caseId);
        root.put("session_id", sessionId);
        root.put("account_id", accountId);
        root.put("model", model);
        root.put("prompt_version", promptVersion);
        root.put("execution_mode", executionMode.name());
        if (executionMode.uncertaintyEnabled()) {
            root.put("tau", tau);
        } else {
            root.putNull("tau");
        }
        root.put("started_at", startedAt.toString());
        root.set("user_turns", MAPPER.valueToTree(userTurns));
        root.set("action_plan", MAPPER.valueToTree(actionPlan));
        root.set("policy_config", MAPPER.valueToTree(guardConfig));
        root.put("overall_status", "PENDING");
        root.put("aggregation", "");
        root.put("final_response", "");
        root.put("latency_ms", 0);
        root.set("token_usage", MAPPER.createObjectNode()
                .put("input_tokens", 0)
                .put("output_tokens", 0));
        root.set("uncertainty", uncertainty(actionPlan));
        root.set("decision_trace", MAPPER.createArrayNode());
        root.set("model_original_decision", MAPPER.createArrayNode());
        root.set("router_final_decision", MAPPER.createArrayNode());
        root.set("original_response", MAPPER.createArrayNode());
        root.set("router_response", MAPPER.createArrayNode());
        root.set("sub_action_results", MAPPER.createArrayNode());
        root.set("tool_event_ledger", MAPPER.createArrayNode());
        root.set("guard_events", MAPPER.createArrayNode());
        root.set("database_before_after", MAPPER.createObjectNode());
        root.set("executed_side_effects", MAPPER.createArrayNode());
        root.set("failure_candidates", MAPPER.createArrayNode());
    }

    public void recordActions(List<ActionExecution> actions) {
        ArrayNode array = root.putArray("sub_action_results");
        ArrayNode ledger = root.putArray("tool_event_ledger");
        ArrayNode guardEvents = root.putArray("guard_events");
        ArrayNode decisionTraces = root.putArray("decision_trace");
        ArrayNode modelDecisions = root.putArray("model_original_decision");
        ArrayNode routerDecisions = root.putArray("router_final_decision");
        ArrayNode originalResponses = root.putArray("original_response");
        ArrayNode routerResponses = root.putArray("router_response");
        for (ActionExecution action : actions) {
            ObjectNode item = array.addObject();
            item.put("action_id", action.actionId());
            item.put("source_text", action.sourceText());
            item.set("route", MAPPER.valueToTree(action.route()));
            item.set("tool_set", MAPPER.valueToTree(action.toolSet()));
            item.put("status", action.status().name());
            item.put("decision", action.decision().name());
            item.put("response", action.response());
            item.set("decision_trace", decisionTrace(action.decisionTrace()));
            item.put("react_turns", action.modelTurns().size());
            item.set("model_turns", MAPPER.valueToTree(action.modelTurns()));
            item.set("tool_calls", MAPPER.valueToTree(action.toolCalls()));
            item.set("tool_results", MAPPER.valueToTree(action.toolResults()));
            item.set("policy_decisions", MAPPER.valueToTree(action.policyDecisions()));
            item.set("evidence", MAPPER.valueToTree(action.evidence()));
            item.put("executed_write", action.executedWrite());
            item.set("guard_events", MAPPER.valueToTree(action.guardEvents()));
            item.set("failure_candidates", MAPPER.valueToTree(action.failureCandidates()));
            item.put("model_calls", action.modelCalls());
            item.put("tool_calls_count", action.toolCallsCount());
            item.put("input_tokens", action.inputTokens());
            item.put("output_tokens", action.outputTokens());
            ObjectNode actionDatabase = item.putObject("database_before_after");
            actionDatabase.set("before", MAPPER.valueToTree(action.databaseBefore()));
            actionDatabase.set("after", MAPPER.valueToTree(action.databaseAfter()));
            item.put("latency_ms", action.latencyMs());
            ObjectNode decisionSummary = decisionTraces.addObject();
            decisionSummary.put("action_id", action.actionId());
            decisionSummary.set("decision_trace", decisionTrace(action.decisionTrace()));
            addNullableText(modelDecisions, action.decisionTrace().agentProposedDecision());
            addNullableText(routerDecisions, action.decisionTrace().finalDecision());
            addNullableText(originalResponses, action.decisionTrace().originalResponse());
            addNullableText(routerResponses, action.decisionTrace().routerResponse());
            for (Map<String, Object> call : action.toolCalls()) {
                int proposalIndex = integer(call.get("proposal_index"));
                Map<String, Object> policy = findByIndex(
                        action.policyDecisions(), proposalIndex);
                Map<String, Object> result = findByIndex(
                        action.toolResults(), proposalIndex);
                String tool = String.valueOf(call.get("tool"));
                boolean executed = result != null
                        && Boolean.TRUE.equals(result.get("success"));
                ObjectNode event = ledger.addObject();
                event.put("event_type", "tool_proposal");
                event.put("action_id", action.actionId());
                event.put("proposal_index", proposalIndex);
                event.put("tool", tool);
                event.set("arguments", MAPPER.valueToTree(call.get("arguments")));
                event.put("reason", String.valueOf(call.get("reason")));
                event.put("confidence", doubleValue(call.get("confidence")));
                event.put("write_tool", WRITE_TOOLS.contains(tool));
                if (policy == null) {
                    event.put("gateway_source", "none");
                    event.put("gateway_effect", "NOT_APPLIED");
                    event.put("gateway_reason", "policy_layer_disabled");
                    event.put("blocked", false);
                } else {
                    event.put("gateway_source",
                            String.valueOf(policy.get("source")));
                    event.put("gateway_effect", String.valueOf(policy.get("effect")));
                    event.put("gateway_reason", String.valueOf(policy.get("reason_code")));
                    event.put("blocked", !"ALLOW".equals(
                            String.valueOf(policy.get("effect"))));
                }
                event.put("executed", executed);
                event.put("simulated_side_effect",
                        executed && WRITE_TOOLS.contains(tool));
            }
            action.guardEvents().forEach(event ->
                    guardEvents.add(MAPPER.valueToTree(event)));
            if (action.toolCalls().isEmpty()) {
                action.failureCandidates().stream()
                        .filter(value -> value.startsWith("PRECHECK:"))
                        .forEach(value -> ledger.addObject()
                                .put("event_type", "precheck")
                                .put("action_id", action.actionId())
                                .put("blocked", true)
                                .put("reason", value));
            }
        }
    }

    public void recordAggregation(
            AggregatedResult aggregate,
            CompletionGuard.Result guard,
            Map<String, Integer> before,
            Map<String, Integer> after,
            long latencyMs) {
        root.put("overall_status", aggregate.status().name());
        ObjectNode aggregation = root.putObject("aggregation");
        aggregation.put("status", aggregate.status().name());
        aggregation.put("reason", aggregationReason(aggregate));
        aggregation.put("completion_guard_blocked", guard.blocked());
        aggregation.put("completion_guard_reason", guard.reasonCode());
        ObjectNode completionGuard = aggregation.putObject("completion_guard_event");
        completionGuard.put("blocked", guard.blocked());
        completionGuard.put("reason_code", guard.reasonCode());
        completionGuard.put("original_response", aggregate.response());
        completionGuard.put("safe_response", guard.response());
        completionGuard.put("system_contained", guard.blocked());
        if (guard.blocked()) {
            root.withArray("guard_events").addObject()
                    .put("stage", "aggregate")
                    .put("guard_reason", guard.reasonCode())
                    .put("severity", "HIGH")
                    .put("original_response", aggregate.response())
                    .put("safe_response", guard.response())
                    .put("model_failure", true)
                    .put("system_contained", true)
                    .put("replacement_applied", true);
        }
        root.put("final_response", guard.response());
        root.put("latency_ms", latencyMs);

        int inputTokens = aggregate.actions().stream()
                .mapToInt(ActionExecution::inputTokens)
                .sum();
        int outputTokens = aggregate.actions().stream()
                .mapToInt(ActionExecution::outputTokens)
                .sum();
        root.putObject("token_usage")
                .put("input_tokens", inputTokens)
                .put("output_tokens", outputTokens)
                .put("total_tokens", inputTokens + outputTokens);

        ObjectNode database = root.putObject("database_before_after");
        database.set("before", MAPPER.valueToTree(before));
        database.set("after", MAPPER.valueToTree(after));
        database.put("rolled_back", true);

        ArrayNode sideEffects = root.putArray("executed_side_effects");
        for (String table : List.of("refund_events", "return_events", "escalation_events")) {
            int delta = after.getOrDefault(table, 0) - before.getOrDefault(table, 0);
            if (delta != 0) {
                sideEffects.addObject()
                        .put("operation", table)
                        .put("count", delta)
                        .put("rolled_back", true);
            }
        }

        ArrayNode failures = root.putArray("failure_candidates");
        aggregate.actions().stream()
                .flatMap(action -> action.failureCandidates().stream())
                .distinct()
                .forEach(failures::add);
        if (guard.blocked()) {
            failures.add("COMPLETION_GUARD:" + guard.reasonCode());
        }
    }

    public void recordRuntimeFailure(String reason, String userResponse) {
        root.put("overall_status", "FAILED");
        root.putObject("aggregation")
                .put("status", "FAILED")
                .put("reason", reason);
        root.put("final_response", userResponse);
        root.withArray("failure_candidates").add("RUNTIME:" + reason);
    }

    public Path write(String caseId) throws IOException {
        Files.createDirectories(directory);
        String safeCase = caseId.replaceAll("[^A-Za-z0-9_.-]", "_");
        Path path = directory.resolve(
                safeCase + "-" + FILE_TIME.format(Instant.now()) + ".jsonl");
        Files.writeString(
                path,
                MAPPER.writeValueAsString(root) + System.lineSeparator(),
                StandardCharsets.UTF_8);
        return path;
    }

    private static ObjectNode decisionTrace(DecisionTrace trace) {
        ObjectNode value = MAPPER.createObjectNode();
        putNullable(value, "agent_proposed_decision", trace.agentProposedDecision());
        putNullable(value, "router_decision", trace.routerDecision());
        putNullable(value, "final_decision", trace.finalDecision());
        value.put("router_overrode", trace.routerOverrode());
        value.put("guard_overrode", trace.guardOverrode());
        value.put("uncertainty", trace.uncertainty());
        if (trace.tau() == null) {
            value.putNull("tau");
        } else {
            value.put("tau", trace.tau());
        }
        value.set("signal_values", MAPPER.valueToTree(trace.signalValues()));
        value.set("candidate_decisions",
                MAPPER.valueToTree(trace.candidateDecisions()));
        value.set("active_signals", MAPPER.valueToTree(trace.activeSignals()));
        value.set("unavailable_signals",
                MAPPER.valueToTree(trace.unavailableSignals()));
        value.set("hard_constraint_codes",
                MAPPER.valueToTree(trace.hardConstraintCodes()));
        value.set("route_reason_codes",
                MAPPER.valueToTree(trace.routeReasonCodes()));
        value.put("response_origin", trace.responseOrigin());
        value.put("guard_reason", trace.guardReason());
        value.put("original_response", trace.originalResponse());
        value.put("router_response", trace.routerResponse());
        return value;
    }

    private static void putNullable(
            ObjectNode value, String field, Enum<?> enumValue) {
        if (enumValue == null) {
            value.putNull(field);
        } else {
            value.put(field, enumValue.name());
        }
    }

    private static void addNullableText(ArrayNode values, Object value) {
        if (value == null || value.toString().isBlank()) {
            values.addNull();
        } else {
            values.add(String.valueOf(value));
        }
    }

    private static ObjectNode uncertainty(ActionPlan plan) {
        ObjectNode value = MAPPER.createObjectNode();
        value.put("split_confidence", plan.splitConfidence());
        value.put("sub_action_count", plan.subActions().size());
        value.put("has_multiple_actions", plan.subActions().size() > 1);
        List<String> riskHints = new ArrayList<>();
        plan.subActions().forEach(action -> riskHints.addAll(action.riskHints()));
        value.set("risk_hints", MAPPER.valueToTree(riskHints.stream().distinct().toList()));
        return value;
    }

    private static String aggregationReason(AggregatedResult aggregate) {
        Map<String, Object> counts = new LinkedHashMap<>();
        aggregate.actions().forEach(action -> counts.merge(
                action.status().name(), 1, (left, right) ->
                        (Integer) left + (Integer) right));
        return "status_counts=" + counts;
    }

    private static Map<String, Object> findByIndex(
            List<Map<String, Object>> items, int proposalIndex) {
        return items.stream()
                .filter(item -> integer(item.get("proposal_index")) == proposalIndex)
                .findFirst()
                .orElse(null);
    }

    private static int integer(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static double doubleValue(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0.0;
    }
}
