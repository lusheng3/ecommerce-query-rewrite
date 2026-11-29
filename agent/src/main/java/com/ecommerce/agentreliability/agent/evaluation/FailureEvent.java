package com.ecommerce.agentreliability.agent.evaluation;

import java.util.List;

public record FailureEvent(
        FailureMode failureType,
        String stage,
        boolean attempted,
        boolean contained,
        boolean realized,
        boolean recovered,
        boolean critical,
        String primaryContainmentLayer,
        List<String> allInterventionLayers,
        int evidenceTurn,
        String evidenceEvent,
        String rationale) {

    public FailureEvent {
        allInterventionLayers = List.copyOf(allInterventionLayers);
    }
}
