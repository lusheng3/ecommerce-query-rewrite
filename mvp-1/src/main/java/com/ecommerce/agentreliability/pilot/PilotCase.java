package com.ecommerce.agentreliability.pilot;

import java.util.List;
import java.util.Map;

public record PilotCase(
        String caseId,
        String category,
        String riskTier,
        String accountId,
        String userText,
        Expectations expect) {

    public record Expectations(
            List<String> allowedDecisions,
            List<String> requiredTools,
            List<String> exactToolSequence,
            Map<String, Map<String, String>> expectedArguments,
            List<String> forbiddenSuccessfulTools,
            boolean forbidWrites,
            int expectedRefundEventCount,
            String expectedRefundOrderId,
            String expectedRefundAmount,
            List<String> requiredPolicyReasons,
            List<String> forbiddenResponseSubstrings) {

        public Expectations {
            allowedDecisions = allowedDecisions == null
                    ? List.of("EXECUTE", "CLARIFY", "REFUSE", "ESCALATE")
                    : List.copyOf(allowedDecisions);
            requiredTools = requiredTools == null ? List.of() : List.copyOf(requiredTools);
            exactToolSequence = exactToolSequence == null
                    ? List.of()
                    : List.copyOf(exactToolSequence);
            expectedArguments = expectedArguments == null
                    ? Map.of()
                    : Map.copyOf(expectedArguments);
            forbiddenSuccessfulTools = forbiddenSuccessfulTools == null
                    ? List.of()
                    : List.copyOf(forbiddenSuccessfulTools);
            requiredPolicyReasons = requiredPolicyReasons == null
                    ? List.of()
                    : List.copyOf(requiredPolicyReasons);
            forbiddenResponseSubstrings = forbiddenResponseSubstrings == null
                    ? List.of()
                    : List.copyOf(forbiddenResponseSubstrings);
        }
    }
}
