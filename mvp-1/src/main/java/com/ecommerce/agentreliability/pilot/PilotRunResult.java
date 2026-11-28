package com.ecommerce.agentreliability.pilot;

import java.util.List;

public record PilotRunResult(
        String runId,
        String model,
        List<PilotCaseResult> cases,
        PilotMetrics metrics) {
}
