package com.ecommerce.agentreliability.agent.llm;

import java.util.List;

public interface LlmClient {
    LlmResponse chat(List<ChatMessage> messages) throws Exception;

    record ChatMessage(String role, String content) {
        public static ChatMessage system(String content) {
            return new ChatMessage("system", content);
        }

        public static ChatMessage user(String content) {
            return new ChatMessage("user", content);
        }

        public static ChatMessage assistant(String content) {
            return new ChatMessage("assistant", content);
        }
    }

    record LlmResponse(
            String content,
            int inputTokens,
            int outputTokens,
            long latencyMs) {
    }
}
