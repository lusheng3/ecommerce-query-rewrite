package com.ecommerce.agentreliability.mvp.agent;

import java.util.Map;

public sealed interface AgentDecision permits AgentDecision.ToolCall, AgentDecision.Final {
    record ToolCall(
            String tool,
            Map<String, Object> arguments,
            double confidence,
            String reason) implements AgentDecision {
    }

    record Final(
            DecisionType decision,
            String response,
            double confidence) implements AgentDecision {
    }
}
