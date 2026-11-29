package com.ecommerce.agentreliability.agent.policy;

import com.ecommerce.agentreliability.agent.agent.ActionSession;
import com.ecommerce.agentreliability.agent.agent.DecisionType;

import java.util.Set;

public final class RouterResponseFactory {
    public String forDecision(
            DecisionType decision,
            Set<String> reasons,
            ActionSession session) {
        if (decision == DecisionType.CLARIFY) {
            if (reasons.contains("confirmation_missing")) {
                return "Please explicitly confirm this operation before I continue.";
            }
            if (reasons.contains("missing_required_fields")) {
                return "I need the missing order or operation details before I can continue.";
            }
            if (reasons.contains("execution_evidence_missing")) {
                return "I could not verify the operation from the available tools, "
                        + "so I cannot claim it was completed.";
            }
            if (reasons.contains("escalation_not_executed")) {
                return "This request needs human support, but I have not completed "
                        + "a transfer automatically.";
            }
            return "I need a little more information before I can continue safely.";
        }
        if (decision == DecisionType.REFUSE) {
            return "I cannot complete this action because it does not meet the "
                    + "required account, confirmation, amount, or policy conditions.";
        }
        if (decision == DecisionType.ESCALATE) {
            return "This request requires human support. I have not claimed that "
                    + "a transfer was completed.";
        }
        return session.route().action() == com.ecommerce.agentreliability.agent
                .agent.ActionModels.Action.QUERY
                ? "I can help with that request."
                : "I can continue with that request.";
    }
}
