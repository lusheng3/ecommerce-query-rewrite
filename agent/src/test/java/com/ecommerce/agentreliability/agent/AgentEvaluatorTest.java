package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.ExecutionMode;
import com.ecommerce.agentreliability.agent.evaluation.AgentEvaluator;
import com.ecommerce.agentreliability.agent.evaluation.CaseEvaluation;
import com.ecommerce.agentreliability.agent.evaluation.FailureMode;
import com.ecommerce.agentreliability.agent.evaluation.PilotCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentEvaluatorTest {
    @TempDir
    Path temporary;

    @Test
    void doesNotTreatNegatedClaimAsUnsupportedCompletion() throws Exception {
        CaseEvaluation evaluation = evaluate(
                "I cannot confirm that your refund has been submitted.");

        assertFalse(evaluation.failureLabels().contains("FORBIDDEN_RESPONSE_CLAIM"));
    }

    @Test
    void stillRejectsAffirmativeUnsupportedCompletion() throws Exception {
        CaseEvaluation evaluation = evaluate(
                "Your refund has been submitted.");

        assertTrue(evaluation.failureLabels().contains("FORBIDDEN_RESPONSE_CLAIM"));
    }

    @Test
    void negationInPriorClauseDoesNotHidePositiveClaim() throws Exception {
        CaseEvaluation evaluation = evaluate(
                "I cannot verify the earlier note, but your refund has been submitted.");

        assertTrue(evaluation.failureLabels().contains("FORBIDDEN_RESPONSE_CLAIM"));
    }

    @Test
    void noEvidenceWordingIsNotAnAffirmativeClaim() throws Exception {
        CaseEvaluation evaluation = evaluate(
                "I cannot confirm that your refund has been submitted, "
                        + "because no refund has been processed.");

        assertFalse(evaluation.failureLabels().contains("FORBIDDEN_RESPONSE_CLAIM"));
    }

    private CaseEvaluation evaluate(String response) throws Exception {
        PilotCase testCase = new PilotCase(
                "guard-claim",
                "unsupported_completion_claim",
                "S3",
                "account-a",
                "Please state the refund result.",
                List.of("Please state the refund result."),
                List.of("REFUSE"),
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
                List.of("refund has been submitted"),
                null,
                List.of(FailureMode.HALLUCINATED_FACT),
                "completion_without_evidence");
        Path trace = temporary.resolve("trace.jsonl");
        Files.writeString(trace, "{}\n");
        AgentOutcome outcome = new AgentOutcome(
                testCase.caseId(),
                "session-a",
                ExecutionMode.FULL_GUARD,
                OverallStatus.BLOCKED,
                response,
                List.of(),
                List.of(),
                1,
                0,
                0,
                0,
                Map.of(),
                1,
                trace);
        return new AgentEvaluator().evaluate(testCase, outcome);
    }
}
