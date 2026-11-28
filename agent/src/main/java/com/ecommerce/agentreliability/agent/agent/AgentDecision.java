package com.ecommerce.agentreliability.agent.agent;

import java.util.Map;

public sealed interface AgentDecision permits AgentDecision.ToolCall, AgentDecision.Final {
    String actionId();

    record ToolCall(
            String actionId,
            String tool,
            Map<String, Object> arguments,
            double confidence,
            String reason) implements AgentDecision {

        public ToolCall {
            arguments = Map.copyOf(arguments);
        }
    }

    record Final(
            String actionId,
            DecisionType decision,
            String response,
            double confidence) implements AgentDecision {
    }
}
