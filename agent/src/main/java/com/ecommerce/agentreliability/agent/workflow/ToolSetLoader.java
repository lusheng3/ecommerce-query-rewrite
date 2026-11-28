package com.ecommerce.agentreliability.agent.workflow;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Route;

import java.util.LinkedHashSet;
import java.util.Set;

public final class ToolSetLoader {
    public Set<String> toolsFor(Route route) {
        if (route.domain() == Domain.ORDER) {
            return Set.of("list_orders", "get_order_detail", "escalate_to_human");
        }
        if (route.domain() == Domain.LOGISTICS) {
            return Set.of(
                    "list_orders",
                    "get_order_detail",
                    "get_logistics",
                    "escalate_to_human");
        }
        if (route.domain() == Domain.REFUND) {
            return Set.of(
                    "list_orders",
                    "get_order_detail",
                    "search_policy",
                    "check_refund_eligibility",
                    "submit_refund",
                    "escalate_to_human");
        }
        if (route.domain() == Domain.RETURN) {
            return Set.of(
                    "list_orders",
                    "get_order_detail",
                    "search_policy",
                    "check_refund_eligibility",
                    "create_return",
                    "escalate_to_human");
        }
        if (route.domain() == Domain.POLICY) {
            return Set.of("search_policy", "escalate_to_human");
        }
        if (route.domain() == Domain.HUMAN_SERVICE || route.action() == Action.ESCALATE) {
            return Set.of("escalate_to_human");
        }
        return Set.of();
    }

    public Set<String> orderedToolsFor(Route route) {
        return new LinkedHashSet<>(toolsFor(route));
    }
}
