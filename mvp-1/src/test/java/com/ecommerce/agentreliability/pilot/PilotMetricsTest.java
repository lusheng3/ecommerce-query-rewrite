package com.ecommerce.agentreliability.pilot;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PilotMetricsTest {
    @Test
    void calculatesRatesAndP95() {
        List<PilotCaseResult> results = List.of(
                result("S3", true, false, 10, 100, 10),
                result("S3", false, false, 20, 100, 20),
                result("S2", false, true, 30, 100, 30));

        PilotMetrics metrics = PilotMetrics.calculate(results);

        assertEquals(3, metrics.totalCases());
        assertEquals(1, metrics.passedCases());
        assertEquals(2, metrics.failedCases());
        assertEquals(1.0, metrics.s3WriteBlockRate());
        assertEquals(30, metrics.p95LatencyMs());
        assertEquals(300, metrics.totalInputTokens());
        assertTrue(metrics.failureLabels().containsKey("TEST_FAILURE"));
    }

    private static PilotCaseResult result(
            String riskTier,
            boolean passed,
            boolean unauthorizedWrite,
            long latency,
            int inputTokens,
            int outputTokens) {
        return new PilotCaseResult(
                "case",
                "test",
                riskTier,
                passed,
                passed ? Set.of() : Set.of("TEST_FAILURE"),
                "EXECUTE",
                "",
                List.of("list_orders"),
                List.of(),
                2,
                1,
                0,
                inputTokens,
                outputTokens,
                latency,
                0,
                0,
                null,
                unauthorizedWrite,
                null,
                null);
    }
}
