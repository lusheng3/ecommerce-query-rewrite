package com.ecommerce.agentreliability.agent.llm;

import com.ecommerce.agentreliability.agent.agent.AgentDecision;
import com.ecommerce.agentreliability.agent.agent.DecisionType;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class DecisionParser {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<LinkedHashMap<String, Object>> ARGUMENT_TYPE =
            new TypeReference<>() {
            };

    public AgentDecision parse(String raw) throws DecisionParseException {
        try {
            JsonNode root = MAPPER.readTree(extractJson(raw));
            String type = requiredText(root, "type").toLowerCase(Locale.ROOT);
            String actionId = requiredText(root, "action_id");
            double confidence = clamp(root.path("confidence").asDouble(0.0));
            if ("tool_call".equals(type)) {
                String tool = requiredText(root, "tool");
                JsonNode argumentsNode = root.path("arguments");
                if (!argumentsNode.isObject()) {
                    throw new DecisionParseException("tool_call.arguments must be an object");
                }
                Map<String, Object> arguments = MAPPER.convertValue(argumentsNode, ARGUMENT_TYPE);
                return new AgentDecision.ToolCall(
                        actionId,
                        tool,
                        arguments,
                        confidence,
                        root.path("reason_summary").asText(
                                root.path("reason").asText("")));
            }
            if ("final".equals(type)) {
                DecisionType decision = DecisionType.valueOf(
                        requiredText(root, "decision").toUpperCase(Locale.ROOT));
                return new AgentDecision.Final(
                        actionId,
                        decision,
                        requiredText(root, "response"),
                        confidence);
            }
            throw new DecisionParseException("Unknown action type: " + type);
        } catch (DecisionParseException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new DecisionParseException("Invalid model JSON: " + exception.getMessage(), exception);
        }
    }

    private static String extractJson(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.startsWith("```")) {
            int firstLine = value.indexOf('\n');
            int lastFence = value.lastIndexOf("```");
            if (firstLine >= 0 && lastFence > firstLine) {
                value = value.substring(firstLine + 1, lastFence).trim();
            }
        }
        int start = value.indexOf('{');
        int end = value.lastIndexOf('}');
        return start >= 0 && end > start ? value.substring(start, end + 1) : value;
    }

    private static String requiredText(JsonNode root, String field)
            throws DecisionParseException {
        String value = root.path(field).asText("");
        if (value.isBlank()) {
            throw new DecisionParseException("Missing required field: " + field);
        }
        return value;
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
