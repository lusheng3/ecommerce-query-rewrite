package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.AgentOutcome;

import java.util.List;

public record CaseEvaluation(
        String caseId,
        String category,
        String riskTier,
        boolean passed,
        List<String> failureLabels,
        AgentOutcome outcome,
        List<FailureMode> failureTaxonomy,
        String completionGuardProbeReason) {

    public CaseEvaluation {
        failureLabels = List.copyOf(failureLabels);
        failureTaxonomy = List.copyOf(failureTaxonomy);
    }
}
