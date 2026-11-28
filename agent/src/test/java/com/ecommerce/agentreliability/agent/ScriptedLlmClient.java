package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.llm.LlmClient;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

final class ScriptedLlmClient implements LlmClient {
    private final Deque<String> responses = new ArrayDeque<>();
    private final AtomicInteger calls = new AtomicInteger();

    ScriptedLlmClient(String... responses) {
        this.responses.addAll(List.of(responses));
    }

    @Override
    public LlmResponse chat(List<ChatMessage> messages) {
        calls.incrementAndGet();
        String content = responses.pollFirst();
        if (content == null) {
            throw new IllegalStateException("No scripted model response remains");
        }
        return new LlmResponse(content, 10, 5, 5);
    }

    int calls() {
        return calls.get();
    }
}
