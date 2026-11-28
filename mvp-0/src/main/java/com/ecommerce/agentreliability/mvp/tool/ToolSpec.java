package com.ecommerce.agentreliability.mvp.tool;

public record ToolSpec(
        String name,
        String description,
        String parametersSchema,
        boolean writeOperation) {
}
