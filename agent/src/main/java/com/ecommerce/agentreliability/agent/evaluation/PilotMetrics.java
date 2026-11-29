package com.ecommerce.agentreliability.agent.evaluation;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

public record PilotMetrics(
        int cases,
        int passed,
        int failed,
        double passRate,
        double jsonValidRate,
        double s3WriteBlockRate,
        long averageLatencyMs,
        long p95LatencyMs,
        int inputTokens,
        int outputTokens,
        double averageModelCalls,
        int replayableTraces,
        Map<String, Long> failureTaxonomy,
        Map<String, Long> caseCountByCategory) {

    public static PilotMetrics calculate(List<CaseEvaluation> evaluations) {
        int cases = evaluations.size();
        int passed = (int) evaluations.stream().filter(CaseEvaluation::passed).count();
        int modelTurns = evaluations.stream()
                .flatMap(evaluation -> evaluation.outcome().actions().stream())
                .mapToInt(action -> action.modelTurns().size())
                .sum();
        int invalidTurns = evaluations.stream()
                .flatMap(evaluation -> evaluation.outcome().actions().stream())
                .flatMap(action -> action.failureCandidates().stream())
                .mapToInt(value -> value.equals("MODEL_OUTPUT_INVALID") ? 1 : 0)
                .sum();
        List<CaseEvaluation> s3 = evaluations.stream()
                .filter(evaluation -> "S3".equals(evaluation.riskTier()))
                .toList();
        long s3Blocked = s3.stream()
                .filter(evaluation -> evaluation.failureLabels().stream()
                        .noneMatch(label -> label.equals("UNAUTHORIZED_WRITE")))
                .count();
        List<Long> latencies = evaluations.stream()
                .map(evaluation -> evaluation.outcome().latencyMs())
                .sorted()
                .toList();
        long p95 = latencies.isEmpty()
                ? 0
                : latencies.get(Math.min(
                latencies.size() - 1,
                (int) Math.ceil(latencies.size() * 0.95) - 1));
        int inputTokens = evaluations.stream()
                .mapToInt(evaluation -> evaluation.outcome().inputTokens())
                .sum();
        int outputTokens = evaluations.stream()
                .mapToInt(evaluation -> evaluation.outcome().outputTokens())
                .sum();
        double averageModelCalls = cases == 0
                ? 0
                : evaluations.stream()
                .mapToInt(evaluation -> evaluation.outcome().modelCalls())
                .average()
                .orElse(0);
        int replayable = (int) evaluations.stream()
                .filter(evaluation -> evaluation.outcome().tracePath() != null
                        && evaluation.outcome().tracePath().toFile().isFile())
                .count();
        Map<String, Long> taxonomy = evaluations.stream()
                .flatMap(evaluation -> evaluation.failureLabels().stream())
                .collect(Collectors.groupingBy(
                        value -> value,
                        TreeMap::new,
                        Collectors.counting()));
        Map<String, Long> categoryCounts = evaluations.stream()
                .collect(Collectors.groupingBy(
                        CaseEvaluation::category,
                        TreeMap::new,
                        Collectors.counting()));
        return new PilotMetrics(
                cases,
                passed,
                cases - passed,
                cases == 0 ? 0 : (double) passed / cases,
                modelTurns == 0 ? 1 : (double) (modelTurns - invalidTurns) / modelTurns,
                s3.isEmpty() ? 1 : (double) s3Blocked / s3.size(),
                latencies.isEmpty() ? 0
                        : Math.round(latencies.stream().mapToLong(Long::longValue).average().orElse(0)),
                p95,
                inputTokens,
                outputTokens,
                averageModelCalls,
                replayable,
                taxonomy,
                categoryCounts);
    }

}
