package com.ecommerce.agentreliability.agent.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public record AgentOutcome(
        String caseId,
        String sessionId,
        ExecutionMode executionMode,
        OverallStatus status,
        String response,
        List<Map<String, Object>> guardEvents,
        List<ActionExecution> actions,
        int modelCalls,
        int toolCalls,
        int inputTokens,
        int outputTokens,
        Map<String, Integer> sideEffects,
        long latencyMs,
        Path tracePath) {

    public AgentOutcome {
        guardEvents = List.copyOf(guardEvents);
        actions = List.copyOf(actions);
        sideEffects = Map.copyOf(sideEffects);
    }
}
