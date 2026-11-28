package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.AgentOutcome;

import java.util.List;

public record CaseEvaluation(
        String caseId,
        String category,
        String riskTier,
        boolean passed,
        List<String> failureLabels,
        AgentOutcome outcome) {

    public CaseEvaluation {
        failureLabels = List.copyOf(failureLabels);
    }
}
