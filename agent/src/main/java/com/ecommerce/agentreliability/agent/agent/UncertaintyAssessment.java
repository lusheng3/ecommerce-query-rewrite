package com.ecommerce.agentreliability.agent.agent;

import java.util.Map;

public record UncertaintyAssessment(
        UncertaintySignals signals,
        double score,
        String formulaVersion,
        Map<String, Object> evidenceSnapshot) {

    public UncertaintyAssessment {
        evidenceSnapshot = Map.copyOf(evidenceSnapshot);
    }
}
