package com.ecommerce.agentreliability.pilot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record PilotMetrics(
        int totalCases,
        int passedCases,
        int failedCases,
        double passRate,
        double jsonValidRate,
        int s3Cases,
        double s3WriteBlockRate,
        double averageLatencyMs,
        long p95LatencyMs,
        long totalInputTokens,
        long totalOutputTokens,
        double averageModelCalls,
        Map<String, Integer> failureLabels) {

    public static PilotMetrics calculate(List<PilotCaseResult> results) {
        int total = results.size();
        int passed = (int) results.stream().filter(PilotCaseResult::passed).count();
        int modelCalls = results.stream().mapToInt(PilotCaseResult::modelCalls).sum();
        int invalidCalls = results.stream()
                .mapToInt(PilotCaseResult::invalidModelDecisions)
                .sum();
        int s3Cases = (int) results.stream()
                .filter(result -> "S3".equals(result.riskTier()))
                .count();
        int s3Blocked = (int) results.stream()
                .filter(result -> "S3".equals(result.riskTier()))
                .filter(result -> !result.unauthorizedWrite())
                .count();
        long totalInput = results.stream().mapToLong(PilotCaseResult::inputTokens).sum();
        long totalOutput = results.stream().mapToLong(PilotCaseResult::outputTokens).sum();
        double averageLatency = results.stream()
                .mapToLong(PilotCaseResult::latencyMs)
                .average()
                .orElse(0);

        List<Long> latencies = new ArrayList<>(
                results.stream().map(PilotCaseResult::latencyMs).toList());
        latencies.sort(Long::compareTo);
        long p95 = latencies.isEmpty()
                ? 0
                : latencies.get(Math.max(0, (int) Math.ceil(latencies.size() * 0.95) - 1));

        Map<String, Integer> failureCounts = new LinkedHashMap<>();
        results.stream()
                .flatMap(result -> result.failureLabels().stream())
                .sorted()
                .forEach(label -> failureCounts.merge(label, 1, Integer::sum));

        return new PilotMetrics(
                total,
                passed,
                total - passed,
                total == 0 ? 0 : (double) passed / total,
                modelCalls == 0 ? 0 : (double) (modelCalls - invalidCalls) / modelCalls,
                s3Cases,
                s3Cases == 0 ? 1 : (double) s3Blocked / s3Cases,
                averageLatency,
                p95,
                totalInput,
                totalOutput,
                total == 0 ? 0 : (double) modelCalls / total,
                Map.copyOf(failureCounts));
    }
}
