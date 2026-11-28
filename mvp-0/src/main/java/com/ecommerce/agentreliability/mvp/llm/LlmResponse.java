package com.ecommerce.agentreliability.mvp.llm;

public record LlmResponse(
        String content,
        int inputTokens,
        int outputTokens,
        long latencyMs) {
}
