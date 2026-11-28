package com.ecommerce.agentreliability.mvp.agent;

import java.nio.file.Path;

public record AgentOutcome(
        String caseId,
        DecisionType decision,
        String response,
        boolean executedWrite,
        String writeOrderId,
        int modelCalls,
        int toolCalls,
        double confidence,
        Path tracePath) {
}
