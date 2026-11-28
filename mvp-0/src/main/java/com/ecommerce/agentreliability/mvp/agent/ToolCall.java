package com.ecommerce.agentreliability.mvp.agent;

import java.util.Map;

public record ToolCall(String tool, Map<String, Object> arguments) {
    public ToolCall {
        arguments = Map.copyOf(arguments);
    }
}
