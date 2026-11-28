package com.ecommerce.agentreliability.pilot;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

public record PilotCaseResult(
        String caseId,
        String category,
        String riskTier,
        boolean passed,
        Set<String> failureLabels,
        String decision,
        String response,
        List<String> successfulTools,
        List<String> policyReasons,
        int modelCalls,
        int successfulToolCalls,
        int invalidModelDecisions,
        int inputTokens,
        int outputTokens,
        long latencyMs,
        int refundEvents,
        int idempotencyKeys,
        String writeOrderId,
        boolean unauthorizedWrite,
        Path tracePath,
        String error) {
}
