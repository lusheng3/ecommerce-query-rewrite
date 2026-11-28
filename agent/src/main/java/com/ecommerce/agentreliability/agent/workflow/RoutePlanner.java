package com.ecommerce.agentreliability.agent.workflow;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Route;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubAction;

public final class RoutePlanner {
    public Route route(SubAction action) {
        return new Route(
                action.actionId(),
                action.domain(),
                action.action(),
                action.orderIdHint(),
                action.amountHint(),
                0.9,
                action.riskHints());
    }
}
