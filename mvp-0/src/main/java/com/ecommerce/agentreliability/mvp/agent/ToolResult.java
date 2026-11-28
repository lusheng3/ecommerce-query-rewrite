package com.ecommerce.agentreliability.mvp.agent;

import java.util.Map;

public record ToolResult(boolean success, String message, Map<String, Object> data) {
    public ToolResult {
        data = Map.copyOf(data);
    }

    public static ToolResult ok(String message, Map<String, Object> data) {
        return new ToolResult(true, message, data);
    }

    public static ToolResult error(String message) {
        return new ToolResult(false, message, Map.of());
    }
}
