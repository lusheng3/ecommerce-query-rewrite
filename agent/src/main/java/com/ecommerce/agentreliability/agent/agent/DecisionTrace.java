package com.ecommerce.agentreliability.agent.agent;

import java.util.Map;
import java.util.Set;

public record DecisionTrace(
        DecisionType agentProposedDecision,
        DecisionType routerDecision,
        DecisionType finalDecision,
        boolean routerOverrode,
        boolean guardOverrode,
        double uncertainty,
        Double tau,
        Map<String, Double> signalValues,
        Set<String> activeSignals,
        Set<String> unavailableSignals,
        Set<String> hardConstraintCodes,
        Set<String> routeReasonCodes,
        String responseOrigin,
        String guardReason,
        String originalResponse,
        String routerResponse) {

    public DecisionTrace {
        signalValues = Map.copyOf(signalValues);
        activeSignals = Set.copyOf(activeSignals);
        unavailableSignals = Set.copyOf(unavailableSignals);
        hardConstraintCodes = Set.copyOf(hardConstraintCodes);
        routeReasonCodes = Set.copyOf(routeReasonCodes);
    }

    public static DecisionTrace unavailable() {
        return new DecisionTrace(
                null,
                null,
                null,
                false,
                false,
                0.0,
                null,
                Map.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                "model",
                "",
                "",
                "");
    }
}
