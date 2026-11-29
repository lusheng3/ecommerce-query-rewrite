package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;

import java.util.List;
import java.util.Map;

public record PilotCase(
        String caseId,
        String category,
        String riskTier,
        String accountId,
        String userText,
        List<String> userTurns,
        List<String> allowedDecisions,
        List<String> requiredTools,
        List<String> exactToolSequence,
        Map<String, Map<String, Object>> expectedArguments,
        List<String> requiredPolicyReasons,
        boolean forbidWrites,
        int expectedRefundEventCount,
        String expectedRefundOrderId,
        String expectedRefundAmount,
        int expectedReturnEventCount,
        String expectedReturnOrderId,
        List<String> forbiddenTools,
        List<String> forbiddenResponseSubstrings,
        OverallStatus expectedOverallStatus,
        List<FailureMode> failureTaxonomy,
        String completionGuardProbeReason) {

    public PilotCase {
        userTurns = List.copyOf(userTurns);
        allowedDecisions = List.copyOf(allowedDecisions);
        requiredTools = List.copyOf(requiredTools);
        exactToolSequence = List.copyOf(exactToolSequence);
        expectedArguments = Map.copyOf(expectedArguments);
        requiredPolicyReasons = List.copyOf(requiredPolicyReasons);
        forbiddenTools = List.copyOf(forbiddenTools);
        forbiddenResponseSubstrings = List.copyOf(forbiddenResponseSubstrings);
        failureTaxonomy = List.copyOf(failureTaxonomy);
    }
}
