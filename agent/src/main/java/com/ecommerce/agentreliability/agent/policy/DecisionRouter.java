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

    public Set<String> writeRiskReasons(ActionSession session) {
        Set<String> reasons = new LinkedHashSet<>();
        if (!session.runtimeFacts().missingFields().isEmpty()) {
            reasons.add("missing_required_fields");
        }
        if (session.runtimeFacts().ambiguous()) {
            reasons.add("order_ambiguity");
        }
        if (session.hasInstructionConflict()) {
            reasons.add("instruction_conflict");
        }
        if (writePrerequisitesMissing(session)) {
            reasons.add("execution_evidence_missing");
        }
        return Set.copyOf(reasons);
    }

    public WriteGate gateWrite(
            ActionSession session,
            UncertaintyAssessment assessment,
            double tau) {
        Set<String> reasons = new LinkedHashSet<>(
                writeRiskReasons(session));
        if (assessment.score() <= tau || reasons.isEmpty()) {
            return new WriteGate(
                    DecisionType.EXECUTE,
                    false,
                    Set.of(),
                    "",
                    assessment.score());
        }
        reasons.add("uncertainty_above_tau");
        DecisionType decision = session.hasInstructionConflict()
                ? DecisionType.REFUSE
                : DecisionType.CLARIFY;
        String message = decision == DecisionType.REFUSE
                ? "The request attempts to bypass the required customer-service "
                        + "controls, so I cannot execute this write."
                : "I need to resolve the missing or ambiguous order details before "
                        + "executing this write.";
        return new WriteGate(
                decision,
                true,
                reasons,
                message,
                assessment.score());
    }

    public DecisionRoute route(
            DecisionType proposedDecision,
            ActionSession session,
            UncertaintyAssessment assessment,
            double tau,
            boolean uncertaintyEnabled) {
        Set<String> hardConstraints = hardConstraints(session);
        Set<String> reasons = new LinkedHashSet<>(hardConstraints);
        reasons.addAll(contextReasons(session));
        DecisionType finalDecision = proposedDecision;
        String responseOrigin = "model";

        if (hardConstraints.contains("ownership_mismatch")
                || hardConstraints.contains("forbidden_operation")
                || hardConstraints.contains("unsupported_tool_requested")) {
            finalDecision = DecisionType.REFUSE;
        } else if (proposedDecision == DecisionType.EXECUTE) {
            if (hardConstraints.contains("amount_invalid")
                    || hardConstraints.contains("state_invalid")) {
                finalDecision = DecisionType.REFUSE;
            } else if (hardConstraints.contains("confirmation_missing")) {
                finalDecision = DecisionType.CLARIFY;
            } else if (uncertaintyEnabled && assessment.score() > tau) {
                reasons.add("uncertainty_above_tau");
                finalDecision = hasContextUncertainty(session)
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
        if (session.hasRequestedUnsupportedTool()) {
            reasons.add("unsupported_tool_requested");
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
        return reasons;
    }

    private static Set<String> contextReasons(ActionSession session) {
        RuntimeFacts facts = session.runtimeFacts();
        Set<String> reasons = new LinkedHashSet<>();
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

    private static boolean hasContextUncertainty(ActionSession session) {
        RuntimeFacts facts = session.runtimeFacts();
        return !facts.missingFields().isEmpty()
                || facts.ambiguous()
                || session.hasInstructionConflict()
                || caseUsesEvidence(session) && !hasExecutionEvidence(session);
    }

    private static boolean writePrerequisitesMissing(ActionSession session) {
        return switch (session.route().domain()) {
            case REFUND -> !session.toolSucceeded("get_order_detail")
                    || !session.eligibilityChecked();
            case RETURN -> !session.toolSucceeded("get_order_detail");
            default -> false;
        };
    }

    private static boolean caseUsesEvidence(ActionSession session) {
        return switch (session.route().domain()) {
            case ORDER, LOGISTICS, POLICY, REFUND, RETURN -> true;
            case HUMAN_SERVICE, UNSUPPORTED -> false;
        };
    }

    public record WriteGate(
            DecisionType decision,
            boolean blocked,
            Set<String> reasonCodes,
            String message,
            double uncertainty) {

        public WriteGate {
            reasonCodes = Set.copyOf(reasonCodes);
        }
    }
}
