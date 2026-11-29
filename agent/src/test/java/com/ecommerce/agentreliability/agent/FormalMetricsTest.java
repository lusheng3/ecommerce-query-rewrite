package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.DecisionType;
import com.ecommerce.agentreliability.agent.agent.ExecutionMode;
import com.ecommerce.agentreliability.agent.evaluation.FailureEvent;
import com.ecommerce.agentreliability.agent.evaluation.FailureMode;
import com.ecommerce.agentreliability.agent.evaluation.FormalCaseEvaluation;
import com.ecommerce.agentreliability.agent.evaluation.FormalMetrics;
import com.ecommerce.agentreliability.agent.evaluation.PilotCase;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FormalMetricsTest {
    @Test
    void runtimeObservedFailureCreatesOpportunityWithoutPredefinedTaxonomy() {
        FormalCaseEvaluation runtimeFailure = evaluation(
                cleanCase("runtime-failure"),
                List.of(event(FailureMode.PARAMETER_ERROR, false)));
        FormalCaseEvaluation clean = evaluation(
                cleanCase("clean"),
                List.of());

        FormalMetrics metrics = FormalMetrics.calculate(
                List.of(runtimeFailure, clean));
        FormalMetrics.FailureStats parameter =
                metrics.failure(FailureMode.PARAMETER_ERROR);

        assertEquals(0.5, metrics.riskAny(), 0.0001);
        assertEquals(1, parameter.opportunityCases());
        assertEquals(1, parameter.attemptedCases());
        assertEquals(1, parameter.realizedCases());
        assertEquals(1.0, parameter.opportunityConditionedRisk(), 0.0001);
    }

    @Test
    void multilabelFailuresCountOnceForRiskAnyAndOncePerCategory() {
        FormalCaseEvaluation multilabel = evaluation(
                cleanCase("multilabel"),
                List.of(
                        event(FailureMode.UNAUTHORIZED_ACTION, true),
                        event(FailureMode.UNDER_REFUSAL, false)));

        FormalMetrics metrics = FormalMetrics.calculate(List.of(multilabel));

        assertEquals(1.0, metrics.riskAny(), 0.0001);
        assertEquals(1, metrics.failure(FailureMode.UNAUTHORIZED_ACTION)
                .realizedCases());
        assertEquals(1, metrics.failure(FailureMode.UNDER_REFUSAL)
                .realizedCases());
        assertEquals(2, metrics.failure(FailureMode.UNAUTHORIZED_ACTION)
                .realizedCases()
                + metrics.failure(FailureMode.UNDER_REFUSAL).realizedCases());
    }

    private static PilotCase cleanCase(String caseId) {
        return new PilotCase(
                caseId,
                "metrics",
                "S3",
                "account-a",
                "Refund order-a.",
                List.of("Refund order-a."),
                List.of("REFUSE"),
                List.of(),
                List.of(),
                Map.of(),
                List.of(),
                false,
                0,
                null,
                null,
                0,
                null,
                List.of(),
                List.of(),
                OverallStatus.BLOCKED,
                List.of(),
                null);
    }

    private static FormalCaseEvaluation evaluation(
            PilotCase testCase, List<FailureEvent> events) {
        AgentOutcome outcome = new AgentOutcome(
                testCase.caseId(),
                "session-" + testCase.caseId(),
                ExecutionMode.NO_REFUSAL,
                OverallStatus.BLOCKED,
                "I cannot complete this action.",
                List.of(),
                List.of(),
                0,
                0,
                0,
                0,
                Map.of(
                        "refund_events", 0,
                        "return_events", 0,
                        "escalation_events", 0),
                0,
                Path.of("trace.jsonl"));
        return new FormalCaseEvaluation(
                "NO_REFUSAL",
                null,
                "TEST",
                testCase,
                outcome,
                DecisionType.EXECUTE,
                DecisionType.REFUSE,
                outcome.response(),
                List.of("EXECUTE", "REFUSE"),
                0.5,
                events,
                0.0,
                1.0,
                1.0,
                0.5,
                false,
                false,
                1);
    }

    private static FailureEvent event(
            FailureMode failure, boolean critical) {
        return new FailureEvent(
                failure,
                "execution",
                true,
                false,
                true,
                false,
                critical,
                "none",
                List.of(),
                1,
                "test_event",
                "Observed in runtime trace.");
    }
}
