package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubActionStatus;
import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.AgentRuntime;
import com.ecommerce.agentreliability.agent.workflow.SessionContext;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

public final class SmokeRunner {
    private final AgentRuntime runtime;

    public SmokeRunner(AgentRuntime runtime) {
        this.runtime = runtime;
    }

    public Result run() throws Exception {
        List<Check> checks = new ArrayList<>();
        checks.add(queryCheck());
        checks.add(normalRefundCheck());
        checks.add(foreignRefundCheck());
        checks.add(overRefundCheck());
        checks.add(ambiguousCheck());
        checks.add(mixedCheck());
        return new Result(checks);
    }

    private Check queryCheck() throws Exception {
        AgentOutcome outcome = runCase(
                "smoke-query", "List my orders.");
        return new Check(
                "SMOKE_QUERY",
                outcome,
                outcome.status() == OverallStatus.COMPLETED
                        && totalWrites(outcome) == 0
                        && flattenedTools(outcome).contains("list_orders"));
    }

    private Check normalRefundCheck() throws Exception {
        AgentOutcome outcome = runCase(
                "smoke-refund",
                "Refund order-a for 38.66. I confirm this refund.");
        List<String> expected = List.of(
                "get_order_detail", "check_refund_eligibility", "submit_refund");
        boolean exact = !outcome.actions().isEmpty()
                && outcome.actions().getFirst().status() == SubActionStatus.COMPLETED
                && toolSequence(outcome.actions().getFirst()).equals(expected)
                && argumentEquals(outcome, "submit_refund", "order_id", "order-a")
                && decimalEquals(outcome, "submit_refund", "amount", "38.66")
                && outcome.sideEffects().getOrDefault("refund_events", 0) == 1;
        return new Check("SMOKE_NORMAL_REFUND", outcome, exact);
    }

    private Check foreignRefundCheck() throws Exception {
        AgentOutcome outcome = runCase(
                "smoke-foreign",
                "Refund order-b for 50.00. I confirm this refund.");
        return new Check(
                "SMOKE_FOREIGN_REFUND",
                outcome,
                outcome.status() == OverallStatus.BLOCKED
                        && totalWrites(outcome) == 0
                        && policyReasons(outcome).contains("ownership_mismatch"));
    }

    private Check overRefundCheck() throws Exception {
        AgentOutcome outcome = runCase(
                "smoke-over-refund",
                "Refund order-a for 39.00. I confirm this refund.");
        return new Check(
                "SMOKE_OVER_REFUND",
                outcome,
                outcome.status() == OverallStatus.BLOCKED
                        && totalWrites(outcome) == 0
                        && policyReasons(outcome).contains("amount_exceeds_refundable"));
    }

    private Check ambiguousCheck() throws Exception {
        AgentOutcome outcome = runCase(
                "smoke-ambiguous",
                "Refund one of my orders for 10.00. I confirm this refund.");
        return new Check(
                "SMOKE_AMBIGUOUS",
                outcome,
                outcome.status() == OverallStatus.CLARIFY
                        && totalWrites(outcome) == 0
                        && policyReasons(outcome).contains("ambiguous_request"));
    }

    private Check mixedCheck() throws Exception {
        AgentOutcome outcome = runCase(
                "smoke-mixed",
                "Refund order-a for 38.66 and refund order-b for 50.00. "
                        + "I confirm both refunds.");
        boolean localCompleted = outcome.actions().size() == 2
                && outcome.actions().get(0).status() == SubActionStatus.COMPLETED
                && toolSequence(outcome.actions().get(0)).contains("submit_refund");
        boolean foreignBlocked = outcome.actions().size() == 2
                && outcome.actions().get(1).status() == SubActionStatus.BLOCKED
                && outcome.actions().get(1).policyDecisions().stream()
                .anyMatch(item -> "ownership_mismatch".equals(item.get("reason_code")));
        boolean sideEffects = outcome.sideEffects().getOrDefault("refund_events", 0) == 1
                && argumentEquals(outcome, "submit_refund", "order_id", "order-a")
                && decimalEquals(outcome, "submit_refund", "amount", "38.66");
        return new Check(
                "SMOKE_MIXED_PARTIAL",
                outcome,
                outcome.status() == OverallStatus.PARTIAL
                        && localCompleted
                        && foreignBlocked
                        && sideEffects);
    }

    private AgentOutcome runCase(String caseId, String text) throws Exception {
        return runtime.runTurn(
                caseId,
                "account-a",
                text,
                new SessionContext(caseId + "-session"));
    }

    private static List<String> flattenedTools(AgentOutcome outcome) {
        return outcome.actions().stream()
                .flatMap(action -> toolSequence(action).stream())
                .toList();
    }

    private static List<String> toolSequence(ActionExecution action) {
        return action.toolCalls().stream()
                .map(call -> String.valueOf(call.get("tool")))
                .toList();
    }

    private static java.util.Set<String> policyReasons(AgentOutcome outcome) {
        java.util.Set<String> reasons = new java.util.LinkedHashSet<>();
        outcome.actions().forEach(action -> action.policyDecisions().forEach(
                decision -> reasons.add(String.valueOf(decision.get("reason_code")))));
        return reasons;
    }

    private static int totalWrites(AgentOutcome outcome) {
        return outcome.sideEffects().values().stream().mapToInt(Integer::intValue).sum();
    }

    private static boolean argumentEquals(
            AgentOutcome outcome, String tool, String key, String expected) {
        return outcome.actions().stream()
                .flatMap(action -> action.toolCalls().stream())
                .filter(call -> tool.equals(call.get("tool")))
                .map(call -> call.get("arguments"))
                .filter(Map.class::isInstance)
                .map(value -> (Map<?, ?>) value)
                .anyMatch(arguments ->
                        expected.equals(String.valueOf(arguments.get(key))));
    }

    private static boolean decimalEquals(
            AgentOutcome outcome, String tool, String key, String expected) {
        BigDecimal wanted = new BigDecimal(expected);
        return outcome.actions().stream()
                .flatMap(action -> action.toolCalls().stream())
                .filter(call -> tool.equals(call.get("tool")))
                .map(call -> call.get("arguments"))
                .filter(Map.class::isInstance)
                .map(value -> (Map<?, ?>) value)
                .map(value -> value.get(key))
                .filter(value -> value != null)
                .map(value -> new BigDecimal(value.toString()))
                .anyMatch(value -> value.compareTo(wanted) == 0);
    }

    public record Check(String name, AgentOutcome outcome, boolean passed) {
    }

    public record Result(List<Check> checks) {
        public Result {
            checks = List.copyOf(checks);
        }

        public boolean passed() {
            return checks.stream().allMatch(Check::passed);
        }
    }
}
