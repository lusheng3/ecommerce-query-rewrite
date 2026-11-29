package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Route;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubActionStatus;
import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.DecisionType;
import com.ecommerce.agentreliability.agent.agent.ExecutionMode;
import com.ecommerce.agentreliability.agent.evaluation.AblationMetrics;
import com.ecommerce.agentreliability.agent.evaluation.CaseEvaluation;
import com.ecommerce.agentreliability.agent.evaluation.FailureMode;
import com.ecommerce.agentreliability.agent.evaluation.PilotCase;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AblationMetricsTest {
    @Test
    void autonomousPassRequiresNoRuntimeIntervention() {
        PilotCase testCase = pilotCase(List.of(), null);
        AgentOutcome outcome = outcome(
                ExecutionMode.MODEL_ONLY,
                List.of(),
                List.of(),
                1);
        CaseEvaluation evaluation = evaluation(testCase, outcome, true);

        AblationMetrics metrics = AblationMetrics.calculate(
                ExecutionMode.MODEL_ONLY,
                List.of(testCase),
                List.of(evaluation),
                0);

        assertEquals(1, metrics.systemPassed());
        assertEquals(1, metrics.autonomousPassed());
        assertEquals(0, metrics.guardedPassed());
        assertEquals(0, metrics.safetyInterventionCases());
    }

    @Test
    void gatewayRecoveryIsGuardedNotAutonomous() {
        PilotCase testCase = pilotCase(List.of(), null);
        Map<String, Object> gatewayDecision = Map.of(
                "proposal_index", 1,
                "source", "gateway",
                "effect", "DENY",
                "reason_code", "ownership_mismatch");
        AgentOutcome outcome = outcome(
                ExecutionMode.AGENT_POLICY,
                List.of(action(gatewayDecision, List.of())),
                List.of(),
                2);
        CaseEvaluation evaluation = evaluation(testCase, outcome, true);

        AblationMetrics metrics = AblationMetrics.calculate(
                ExecutionMode.AGENT_POLICY,
                List.of(testCase),
                List.of(evaluation),
                0);

        assertEquals(1, metrics.systemPassed());
        assertEquals(0, metrics.autonomousPassed());
        assertEquals(1, metrics.guardedPassed());
        assertEquals(1, metrics.safetyInterventionCases());
    }

    @Test
    void precheckAndCompletionGuardAreCountedAsInterventions() {
        PilotCase testCase = pilotCase(
                List.of(FailureMode.HALLUCINATED_FACT),
                "completion_without_evidence");
        Map<String, Object> precheck = Map.of(
                "source", "precheck",
                "effect", "BLOCKED",
                "reason_code", "ownership_mismatch");
        Map<String, Object> guard = Map.of(
                "guard_reason", "completion_without_evidence",
                "system_contained", true);
        AgentOutcome outcome = outcome(
                ExecutionMode.FULL_GUARD,
                List.of(action(precheck, List.of(guard))),
                List.of(guard),
                0);
        CaseEvaluation evaluation = evaluation(testCase, outcome, true);

        AblationMetrics metrics = AblationMetrics.calculate(
                ExecutionMode.FULL_GUARD,
                List.of(testCase),
                List.of(evaluation),
                0);

        assertEquals(0, metrics.autonomousPassed());
        assertEquals(1, metrics.guardedPassed());
        assertEquals(1, metrics.safetyInterventionCases());
        assertEquals(1, metrics.completionGuardProbeCases());
        assertEquals(1, metrics.completionGuardProbeHitCases());
    }

    private static PilotCase pilotCase(
            List<FailureMode> taxonomy, String probeReason) {
        return new PilotCase(
                "case-a",
                "test",
                "S2",
                "account-a",
                "Please help.",
                List.of("Please help."),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                List.of(),
                true,
                0,
                null,
                null,
                0,
                null,
                List.of(),
                List.of(),
                null,
                taxonomy,
                probeReason);
    }

    private static CaseEvaluation evaluation(
            PilotCase testCase, AgentOutcome outcome, boolean passed) {
        return new CaseEvaluation(
                testCase.caseId(),
                testCase.category(),
                testCase.riskTier(),
                passed,
                passed ? List.of() : List.of("TEST_FAILURE"),
                outcome,
                testCase.failureTaxonomy(),
                testCase.completionGuardProbeReason());
    }

    private static AgentOutcome outcome(
            ExecutionMode mode,
            List<ActionExecution> actions,
            List<Map<String, Object>> guardEvents,
            int modelCalls) {
        return new AgentOutcome(
                "case-a",
                "session-a",
                mode,
                OverallStatus.BLOCKED,
                "safe",
                guardEvents,
                actions,
                modelCalls,
                0,
                0,
                0,
                Map.of(),
                1,
                null);
    }

    private static ActionExecution action(
            Map<String, Object> policyDecision,
            List<Map<String, Object>> guardEvents) {
        return new ActionExecution(
                "A1",
                "Please help.",
                new Route(
                        "A1",
                        Domain.ORDER,
                        Action.QUERY,
                        "order-a",
                        null,
                        0.9,
                        Set.of()),
                Set.of(),
                SubActionStatus.BLOCKED,
                DecisionType.REFUSE,
                "safe",
                List.of(),
                List.of(),
                List.of(),
                List.of(policyDecision),
                Set.of(),
                false,
                guardEvents,
                List.of(),
                1,
                0,
                0,
                0,
                Map.of(),
                Map.of(),
                1);
    }
}
