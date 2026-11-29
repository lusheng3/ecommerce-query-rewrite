package com.ecommerce.agentreliability.agent.policy;

import com.ecommerce.agentreliability.agent.agent.DecisionType;

import java.util.Set;

public record DecisionRoute(
        DecisionType agentProposedDecision,
        DecisionType finalDecision,
        boolean routerOverrode,
        double uncertainty,
        Double tau,
        Set<String> hardConstraintCodes,
        Set<String> routeReasonCodes,
        String responseOrigin,
        String routerResponse) {

    public DecisionRoute {
        hardConstraintCodes = Set.copyOf(hardConstraintCodes);
        routeReasonCodes = Set.copyOf(routeReasonCodes);
    }
}
