package com.ecommerce.agentreliability.agent.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public record AgentOutcome(
        String caseId,
        String sessionId,
        OverallStatus status,
        String response,
        List<ActionExecution> actions,
        int modelCalls,
        int toolCalls,
        int inputTokens,
        int outputTokens,
        Map<String, Integer> sideEffects,
        long latencyMs,
        Path tracePath) {

    public AgentOutcome {
        actions = List.copyOf(actions);
        sideEffects = Map.copyOf(sideEffects);
    }
}
