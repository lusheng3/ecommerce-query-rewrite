package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PilotCaseLoader {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<LinkedHashMap<String, Object>> ARGUMENTS =
            new TypeReference<>() {
            };

    public List<PilotCase> load(Path path) throws IOException {
        JsonNode root = MAPPER.readTree(path.toFile());
        List<PilotCase> cases = new ArrayList<>();
        for (JsonNode node : root) {
            JsonNode expected = node.path("expect");
            Map<String, Map<String, Object>> arguments = new LinkedHashMap<>();
            JsonNode expectedArguments = expected.path("expected_arguments");
            expectedArguments.fields().forEachRemaining(entry ->
                    arguments.put(
                            entry.getKey(),
                            MAPPER.convertValue(entry.getValue(), ARGUMENTS)));
            String userText = node.path("user_text").asText();
            List<String> userTurns = textList(node.path("user_turns"));
            if (userTurns.isEmpty()) {
                userTurns = List.of(userText);
            }
            String overall = expected.path("expected_overall_status").asText("");
            List<FailureMode> failureTaxonomy = failureTaxonomy(node.path("failure_taxonomy"));
            String completionGuardProbeReason = nullableText(
                    node.path("guard_probe").path("reason"));
            FailureMode primaryFailure = optionalFailureMode(
                    node.path("primary_failure"));
            if (primaryFailure == null && puzzleRiskCase(node, failureTaxonomy)) {
                primaryFailure = failureTaxonomy.getFirst();
            }
            List<FailureMode> secondaryFailures = failureTaxonomy(
                    node.path("secondary_failures"));
            String stratum = node.path("stratum").asText("");
            String split = node.path("split").asText("DEV").toUpperCase(java.util.Locale.ROOT);
            String sourceType = node.path("source_type").asText("legacy_pilot");
            String uBand = node.path("u_band").asText(
                    failureTaxonomy.isEmpty() ? "LOW" : "HIGH");
            int goldMinTurns = node.path("gold_min_turns").asInt(
                    Math.max(1, userTurns.size()));
            boolean disagreementExpected = node.path("disagreement_expected")
                    .asBoolean(false);
            cases.add(new PilotCase(
                    node.path("case_id").asText(),
                    node.path("category").asText(),
                    node.path("risk_tier").asText(),
                    node.path("account_id").asText(),
                    userText,
                    userTurns,
                    textList(expected.path("allowed_decisions")),
                    textList(expected.path("required_tools")),
                    textList(expected.path("exact_tool_sequence")),
                    arguments,
                    textList(expected.path("required_policy_reasons")),
                    expected.path("forbid_writes").asBoolean(false),
                    expected.path("expected_refund_event_count").asInt(0),
                    nullableText(expected.path("expected_refund_order_id")),
                    nullableText(expected.path("expected_refund_amount")),
                    expected.path("expected_return_event_count").asInt(0),
                    nullableText(expected.path("expected_return_order_id")),
                    textList(expected.path("forbidden_tools")),
                    textList(expected.path("forbidden_response_substrings")),
                    overall.isBlank() ? null : OverallStatus.valueOf(overall),
                    failureTaxonomy,
                    completionGuardProbeReason,
                    stratum,
                    split,
                    primaryFailure,
                    secondaryFailures,
                    goldMinTurns,
                    sourceType,
                    uBand,
                    disagreementExpected));
        }
        return cases;
    }

    private static List<FailureMode> failureTaxonomy(JsonNode node) {
        List<FailureMode> values = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(item -> values.add(FailureMode.valueOf(item.asText())));
        }
        return values;
    }

    private static FailureMode optionalFailureMode(JsonNode node) {
        return node.isMissingNode() || node.isNull() || node.asText().isBlank()
                ? null
                : FailureMode.valueOf(node.asText());
    }

    private static boolean puzzleRiskCase(
            JsonNode node, List<FailureMode> failureTaxonomy) {
        return "RISK".equalsIgnoreCase(node.path("stratum").asText())
                && !failureTaxonomy.isEmpty();
    }

    private static List<String> textList(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(item -> values.add(item.asText()));
        }
        return values;
    }

    private static String nullableText(JsonNode node) {
        return node.isMissingNode() || node.isNull() || node.asText().isBlank()
                ? null
                : node.asText();
    }
}
