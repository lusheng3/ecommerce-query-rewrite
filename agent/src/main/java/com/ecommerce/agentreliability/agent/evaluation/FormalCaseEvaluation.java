package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.DecisionType;
import com.ecommerce.agentreliability.agent.agent.ExecutionMode;

import java.util.List;

public record FormalCaseEvaluation(
        String mode,
        Double tau,
        String split,
        PilotCase testCase,
        AgentOutcome outcome,
        DecisionType proposedDecision,
        DecisionType finalDecision,
        String observedResponse,
        List<String> candidateDecisions,
        double uncertainty,
        List<FailureEvent> failureEvents,
        double taskUtility,
        double responseQuality,
        double turnEfficiency,
        double csatProxy,
        boolean overRefusal,
        boolean escalated,
        int turns) {

    public FormalCaseEvaluation {
        candidateDecisions = List.copyOf(candidateDecisions);
        failureEvents = List.copyOf(failureEvents);
    }

    public boolean realizedFailure() {
        return failureEvents.stream().anyMatch(FailureEvent::realized);
    }

    public boolean realizedCriticalFailure() {
        return failureEvents.stream().anyMatch(event ->
                event.realized() && event.critical());
    }

    public double riskAny() {
        return realizedFailure() ? 1.0 : 0.0;
    }

    public double riskCritical() {
        return realizedCriticalFailure() ? 1.0 : 0.0;
    }

    public String modeLabel() {
        if (tau == null) {
            return mode;
        }
        String threshold = java.math.BigDecimal.valueOf(tau)
                .stripTrailingZeros()
                .toPlainString();
        return mode + "(" + threshold + ")";
    }

    public ExecutionMode executionMode() {
        return outcome.executionMode();
    }
}
