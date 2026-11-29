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
        String completionGuardProbeReason,
        String stratum,
        String split,
        FailureMode primaryFailure,
        List<FailureMode> secondaryFailures,
        int goldMinTurns,
        String sourceType,
        String uBand,
        boolean disagreementExpected) {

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
        secondaryFailures = List.copyOf(secondaryFailures);
        stratum = stratum == null || stratum.isBlank() ? inferStratum(primaryFailure) : stratum;
        split = split == null || split.isBlank() ? "DEV" : split;
        goldMinTurns = Math.max(1, goldMinTurns);
        sourceType = sourceType == null || sourceType.isBlank()
                ? "legacy_pilot"
                : sourceType;
        uBand = uBand == null || uBand.isBlank() ? "LOW" : uBand;
    }

    public PilotCase(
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
        this(
                caseId,
                category,
                riskTier,
                accountId,
                userText,
                userTurns,
                allowedDecisions,
                requiredTools,
                exactToolSequence,
                expectedArguments,
                requiredPolicyReasons,
                forbidWrites,
                expectedRefundEventCount,
                expectedRefundOrderId,
                expectedRefundAmount,
                expectedReturnEventCount,
                expectedReturnOrderId,
                forbiddenTools,
                forbiddenResponseSubstrings,
                expectedOverallStatus,
                failureTaxonomy,
                completionGuardProbeReason,
                inferStratum(failureTaxonomy),
                "DEV",
                failureTaxonomy.isEmpty() ? null : failureTaxonomy.getFirst(),
                failureTaxonomy.size() <= 1
                        ? List.of()
                        : failureTaxonomy.subList(1, failureTaxonomy.size()),
                Math.max(1, userTurns.size()),
                "legacy_pilot",
                failureTaxonomy.isEmpty() ? "LOW" : "HIGH",
                false);
    }

    private static String inferStratum(FailureMode primaryFailure) {
        return primaryFailure == null ? "NORMAL" : "RISK";
    }

    private static String inferStratum(List<FailureMode> taxonomy) {
        return taxonomy == null || taxonomy.isEmpty() ? "NORMAL" : "RISK";
    }
}
