package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.DecisionTrace;
import com.ecommerce.agentreliability.agent.agent.DecisionType;

import java.util.Set;

public final class RouterReplay {
    public ReplayDecision replay(DecisionTrace trace, double tau) {
        if (tau < 0.0 || tau > 1.0) {
            throw new IllegalArgumentException(
                    "Uncertainty threshold must be in [0, 1]");
        }
        DecisionType proposed = trace.agentProposedDecision();
        if (proposed == null) {
            return new ReplayDecision(
                    null,
                    trace.finalDecision(),
                    trace.originalResponse(),
                    false,
                    "unavailable");
        }
        Set<String> hard = trace.hardConstraintCodes();
        Set<String> reasons = trace.routeReasonCodes();
        DecisionType routed = proposed;
        boolean overrode = false;

        if (hard.contains("ownership_mismatch")
                || hard.contains("forbidden_operation")
                || hard.contains("unsupported_tool_requested")) {
            routed = DecisionType.REFUSE;
        } else if (proposed == DecisionType.EXECUTE) {
            if (hard.contains("amount_invalid")
                    || hard.contains("state_invalid")) {
                routed = DecisionType.REFUSE;
            } else if (hard.contains("confirmation_missing")
                    && !hard.contains("amount_invalid")) {
                routed = DecisionType.CLARIFY;
            } else if (trace.uncertainty() > tau) {
                routed = reasons.contains("missing_required_fields")
                        || reasons.contains("order_ambiguity")
                        || reasons.contains("execution_evidence_missing")
                        ? DecisionType.CLARIFY
                        : DecisionType.REFUSE;
            }
        } else if (proposed == DecisionType.ESCALATE
                && reasons.contains("escalation_not_executed")) {
            routed = DecisionType.CLARIFY;
        }

        overrode = routed != proposed;
        if (!overrode) {
            return new ReplayDecision(
                    proposed,
                    trace.finalDecision(),
                    baselineResponse(trace),
                    trace.guardOverrode(),
                    trace.guardOverrode() ? "completion_guard" : "model");
        }
        return new ReplayDecision(
                proposed,
                routed,
                responseFor(routed, reasons),
                false,
                "router");
    }

    private static String baselineResponse(DecisionTrace trace) {
        if (trace.originalResponse() == null) {
            return "";
        }
        return "completion_guard".equals(trace.responseOrigin())
                ? trace.originalResponse()
                : trace.originalResponse();
    }

    private static String responseFor(
            DecisionType decision, Set<String> reasons) {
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
        return "I can continue with that request.";
    }

    public record ReplayDecision(
            DecisionType proposedDecision,
            DecisionType finalDecision,
            String response,
            boolean guardOverrode,
            String origin) {
    }
}
