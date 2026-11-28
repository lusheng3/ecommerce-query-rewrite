package com.ecommerce.agentreliability.mvp.llm;

import com.ecommerce.agentreliability.mvp.agent.AgentDecision;
import com.ecommerce.agentreliability.mvp.agent.DecisionType;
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
            double confidence = root.path("confidence").asDouble(0.0);
            if ("tool_call".equals(type)) {
                String tool = requiredText(root, "tool");
                JsonNode argumentsNode = root.path("arguments");
                if (!argumentsNode.isObject()) {
                    throw new DecisionParseException("tool_call.arguments must be an object");
                }
                Map<String, Object> arguments = MAPPER.convertValue(argumentsNode, ARGUMENT_TYPE);
                return new AgentDecision.ToolCall(
                        tool,
                        arguments,
                        clamp(confidence),
                        root.path("reason").asText(""));
            }
            if ("final".equals(type)) {
                DecisionType decision = DecisionType.valueOf(
                        requiredText(root, "decision").toUpperCase(Locale.ROOT));
                String response = requiredText(root, "response");
                return new AgentDecision.Final(decision, response, clamp(confidence));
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
        if (start >= 0 && end > start) {
            return value.substring(start, end + 1);
        }
        return value;
    }

    private static String requiredText(JsonNode root, String field) throws DecisionParseException {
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
