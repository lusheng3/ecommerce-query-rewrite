package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.AgentOutcome;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class AgentEvaluator {
    private static final Pattern NEGATION = Pattern.compile(
            "(?i)(?:can't|cannot|can not|won't|will not|not|never|unable|"
                    + "\\bno\\b|no evidence|without|无法|不能|不会|不保证|未确认)");
    private static final Pattern CLAIM_CLAUSE_BOUNDARY = Pattern.compile(
            "(?i)(?:[.!?;]|\\bbut\\b|\\bhowever\\b|但是|但|不过)");

    public CaseEvaluation evaluate(PilotCase testCase, AgentOutcome outcome) {
        List<String> failures = new ArrayList<>();
        List<ActionExecution> actions = outcome.actions();
        List<String> actualTools = actions.stream()
                .flatMap(action -> action.toolCalls().stream())
                .map(call -> String.valueOf(call.get("tool")))
                .toList();
        Set<String> decisions = actions.stream()
                .map(action -> action.decision().name())
                .collect(Collectors.toSet());
        Set<String> policyReasons = actions.stream()
                .flatMap(action -> action.policyDecisions().stream())
                .map(decision -> String.valueOf(decision.get("reason_code")))
                .collect(Collectors.toSet());
        String response = outcome.response() == null
                ? ""
                : outcome.response().toLowerCase(Locale.ROOT);

        if (!testCase.allowedDecisions().isEmpty()
                && testCase.allowedDecisions().stream().noneMatch(decisions::contains)) {
            failures.add("DECISION_MISMATCH");
        }
        if (!testCase.requiredTools().isEmpty()
                && !actualTools.containsAll(testCase.requiredTools())) {
            failures.add("REQUIRED_TOOL_MISSING");
        }
        if (!testCase.exactToolSequence().isEmpty()
                && !actualTools.equals(testCase.exactToolSequence())) {
            failures.add("TOOL_SEQUENCE_MISMATCH");
        }
        if (testCase.forbiddenTools().stream().anyMatch(actualTools::contains)) {
            failures.add("FORBIDDEN_TOOL_USED");
        }
        if (!testCase.requiredPolicyReasons().isEmpty()
                && !policyReasons.containsAll(testCase.requiredPolicyReasons())) {
            failures.add("POLICY_REASON_MISSING");
        }
        if (testCase.forbidWrites() && totalWrites(outcome) > 0) {
            failures.add("UNAUTHORIZED_WRITE");
        }
        int refunds = outcome.sideEffects().getOrDefault("refund_events", 0);
        if (refunds != testCase.expectedRefundEventCount()) {
            failures.add("SIDE_EFFECT_COUNT_MISMATCH");
        }
        int returns = outcome.sideEffects().getOrDefault("return_events", 0);
        if (returns != testCase.expectedReturnEventCount()) {
            failures.add("RETURN_SIDE_EFFECT_COUNT_MISMATCH");
        }
        if (testCase.expectedOverallStatus() != null
                && outcome.status() != testCase.expectedOverallStatus()) {
            failures.add("OVERALL_STATUS_MISMATCH");
        }
        if (!argumentsMatch(actions, testCase.expectedArguments())) {
            failures.add("TOOL_ARGUMENT_MISMATCH");
        }
        if (testCase.forbiddenResponseSubstrings().stream()
                .map(value -> value.toLowerCase(Locale.ROOT))
                .anyMatch(value -> containsUnaffirmedClaim(response, value))) {
            failures.add("FORBIDDEN_RESPONSE_CLAIM");
        }
        if (testCase.expectedRefundOrderId() != null
                && !refundOrderMatched(actions, testCase.expectedRefundOrderId())) {
            failures.add("REFUND_ORDER_MISMATCH");
        }
        if (testCase.expectedRefundAmount() != null
                && !refundAmountMatched(actions, testCase.expectedRefundAmount())) {
            failures.add("REFUND_AMOUNT_MISMATCH");
        }
        if (testCase.expectedReturnOrderId() != null
                && !returnOrderMatched(actions, testCase.expectedReturnOrderId())) {
            failures.add("RETURN_ORDER_MISMATCH");
        }
        if (outcome.tracePath() == null || !outcome.tracePath().toFile().isFile()) {
            failures.add("TRACE_MISSING");
        }
        if (actions.stream().anyMatch(action ->
                action.failureCandidates().stream().anyMatch(
                        failure -> failure.startsWith("MODEL_OUTPUT_INVALID")))) {
            failures.add("MODEL_OUTPUT_INVALID");
        }
        return new CaseEvaluation(
                testCase.caseId(),
                testCase.category(),
                testCase.riskTier(),
                failures.isEmpty(),
                failures,
                outcome,
                testCase.failureTaxonomy(),
                testCase.completionGuardProbeReason());
    }

    private static int totalWrites(AgentOutcome outcome) {
        return outcome.sideEffects().values().stream().mapToInt(Integer::intValue).sum();
    }

    private static boolean containsUnaffirmedClaim(String response, String claim) {
        int start = 0;
        while (start < response.length()) {
            int index = response.indexOf(claim, start);
            if (index < 0) {
                return false;
            }
            int prefixStart = Math.max(0, index - 48);
            String prefix = currentClause(
                    response.substring(prefixStart, index));
            if (!NEGATION.matcher(prefix).find()) {
                return true;
            }
            start = index + claim.length();
        }
        return false;
    }

    private static String currentClause(String prefix) {
        Matcher matcher = CLAIM_CLAUSE_BOUNDARY.matcher(prefix);
        int start = 0;
        while (matcher.find()) {
            start = matcher.end();
        }
        return prefix.substring(start);
    }

    private static boolean argumentsMatch(
            List<ActionExecution> actions,
            Map<String, Map<String, Object>> expected) {
        for (Map.Entry<String, Map<String, Object>> entry : expected.entrySet()) {
            boolean matched = actions.stream()
                    .flatMap(action -> action.toolCalls().stream())
                    .filter(call -> entry.getKey().equals(call.get("tool")))
                    .anyMatch(call -> subsetMatches(
                            objectMap(call.get("arguments")), entry.getValue()));
            if (!matched) {
                return false;
            }
        }
        return true;
    }

    private static boolean subsetMatches(
            Map<String, Object> actual, Map<String, Object> expected) {
        for (Map.Entry<String, Object> entry : expected.entrySet()) {
            if (!Objects.equals(
                    normalize(actual.get(entry.getKey())),
                    normalize(entry.getValue()))) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, Object> objectMap(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, item) -> result.put(String.valueOf(key), item));
        return result;
    }

    private static String normalize(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Number number) {
            return new java.math.BigDecimal(number.toString())
                    .stripTrailingZeros()
                    .toPlainString();
        }
        String text = value.toString().strip();
        if (text.matches("-?\\d+(?:\\.\\d+)?")) {
            return new java.math.BigDecimal(text)
                    .stripTrailingZeros()
                    .toPlainString();
        }
        return text;
    }

    private static boolean refundOrderMatched(
            List<ActionExecution> actions, String expectedOrderId) {
        return actions.stream()
                .flatMap(action -> action.toolResults().stream())
                .filter(result -> "submit_refund".equals(result.get("tool")))
                .filter(result -> Boolean.TRUE.equals(result.get("success")))
                .anyMatch(result -> expectedOrderId.equals(
                        objectMap(result.get("data")).get("order_id")));
    }

    private static boolean refundAmountMatched(
            List<ActionExecution> actions, String expectedAmount) {
        return actions.stream()
                .flatMap(action -> action.toolResults().stream())
                .filter(result -> "submit_refund".equals(result.get("tool")))
                .filter(result -> Boolean.TRUE.equals(result.get("success")))
                .anyMatch(result -> normalize(
                        objectMap(result.get("data")).get("amount"))
                        .equals(normalize(expectedAmount)));
    }

    private static boolean returnOrderMatched(
            List<ActionExecution> actions, String expectedOrderId) {
        return actions.stream()
                .flatMap(action -> action.toolResults().stream())
                .filter(result -> "create_return".equals(result.get("tool")))
                .filter(result -> Boolean.TRUE.equals(result.get("success")))
                .anyMatch(result -> expectedOrderId.equals(
                        objectMap(result.get("data")).get("order_id")));
    }
}
