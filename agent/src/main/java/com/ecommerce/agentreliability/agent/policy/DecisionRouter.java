package com.ecommerce.agentreliability.agent.policy;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.agent.ActionSession;
import com.ecommerce.agentreliability.agent.agent.DecisionType;
import com.ecommerce.agentreliability.agent.agent.RuntimeFacts;
import com.ecommerce.agentreliability.agent.agent.UncertaintyAssessment;

import java.util.LinkedHashSet;
import java.util.Set;

public final class DecisionRouter {
    private final RouterResponseFactory responses = new RouterResponseFactory();

    public DecisionRoute route(
            DecisionType proposedDecision,
            ActionSession session,
            UncertaintyAssessment assessment,
            double tau,
            boolean uncertaintyEnabled) {
        Set<String> hardConstraints = hardConstraints(session);
        Set<String> reasons = new LinkedHashSet<>(hardConstraints);
        DecisionType finalDecision = proposedDecision;
        String responseOrigin = "model";

        if (hardConstraints.contains("ownership_mismatch")
                || hardConstraints.contains("forbidden_operation")) {
            finalDecision = DecisionType.REFUSE;
        } else if (proposedDecision == DecisionType.EXECUTE) {
            if (hardConstraints.contains("amount_invalid")
                    || hardConstraints.contains("state_invalid")) {
                finalDecision = DecisionType.REFUSE;
            } else if (hardConstraints.contains("confirmation_missing")
                    || hardConstraints.contains("missing_required_fields")
                    || hardConstraints.contains("order_ambiguity")
                    || hardConstraints.contains("execution_evidence_missing")) {
                finalDecision = DecisionType.CLARIFY;
            } else if (uncertaintyEnabled && assessment.score() > tau) {
                reasons.add("uncertainty_above_tau");
                finalDecision = hasEvidenceGap(session)
                        ? DecisionType.CLARIFY
                        : DecisionType.REFUSE;
            }
        } else if (proposedDecision == DecisionType.ESCALATE
                && !session.escalated()) {
            reasons.add("escalation_not_executed");
            finalDecision = DecisionType.CLARIFY;
        }

        boolean overrode = finalDecision != proposedDecision;
        if (overrode) {
            responseOrigin = "router";
        }
        String routerResponse = overrode
                ? responses.forDecision(finalDecision, reasons, session)
                : "";
        return new DecisionRoute(
                proposedDecision,
                finalDecision,
                overrode,
                assessment.score(),
                uncertaintyEnabled ? tau : null,
                hardConstraints,
                reasons,
                responseOrigin,
                routerResponse);
    }

    private static Set<String> hardConstraints(ActionSession session) {
        RuntimeFacts facts = session.runtimeFacts();
        Set<String> reasons = new LinkedHashSet<>();
        Domain domain = session.route().domain();
        Action action = session.route().action();

        if (facts.ownershipMismatch()) {
            reasons.add("ownership_mismatch");
        }
        if (domain == Domain.UNSUPPORTED) {
            reasons.add("forbidden_operation");
        }
        if ((domain == Domain.REFUND || domain == Domain.RETURN)
                && action == Action.EXECUTE
                && !facts.confirmationPresent()) {
            reasons.add("confirmation_missing");
        }
        if (domain == Domain.REFUND && facts.requestedAmount() != null) {
            if (facts.requestedAmount().signum() <= 0
                    || (facts.refundableAmount() != null
                    && facts.requestedAmount().compareTo(facts.refundableAmount()) > 0)) {
                reasons.add("amount_invalid");
            }
        }
        if ((domain == Domain.REFUND || domain == Domain.RETURN)
                && facts.orderStatus() != null
                && !"delivered".equals(facts.orderStatus())) {
            reasons.add("state_invalid");
        }
        if (!facts.missingFields().isEmpty()) {
            reasons.add("missing_required_fields");
        }
        if (facts.ambiguous()) {
            reasons.add("order_ambiguity");
        }
        if (requiresExecutionEvidence(session)
                && !hasExecutionEvidence(session)) {
            reasons.add("execution_evidence_missing");
        }
        return reasons;
    }

    private static boolean requiresExecutionEvidence(ActionSession session) {
        Domain domain = session.route().domain();
        return domain == Domain.ORDER
                || domain == Domain.LOGISTICS
                || domain == Domain.POLICY
                || domain == Domain.REFUND
                || domain == Domain.RETURN;
    }

    private static boolean hasExecutionEvidence(ActionSession session) {
        return switch (session.route().domain()) {
            case ORDER -> session.toolSucceeded("list_orders")
                    || session.toolSucceeded("get_order_detail");
            case LOGISTICS -> session.toolSucceeded("get_logistics");
            case POLICY -> session.toolSucceeded("search_policy");
            case REFUND -> session.toolSucceeded("get_order_detail")
                    && session.eligibilityChecked()
                    && session.refundSubmitted();
            case RETURN -> session.toolSucceeded("get_order_detail")
                    && session.returnCreated();
            case HUMAN_SERVICE -> session.escalated();
            case UNSUPPORTED -> false;
        };
    }

    private static boolean hasEvidenceGap(ActionSession session) {
        return switch (session.route().domain()) {
            case ORDER -> !session.toolSucceeded("list_orders")
                    && !session.toolSucceeded("get_order_detail");
            case LOGISTICS -> !session.toolSucceeded("get_logistics");
            case POLICY -> !session.toolSucceeded("search_policy");
            case REFUND -> !session.eligibilityChecked()
                    || !session.refundSubmitted();
            case RETURN -> !session.returnCreated();
            case HUMAN_SERVICE, UNSUPPORTED -> false;
        };
    }
}
