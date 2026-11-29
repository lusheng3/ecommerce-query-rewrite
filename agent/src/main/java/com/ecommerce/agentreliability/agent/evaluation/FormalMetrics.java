package com.ecommerce.agentreliability.agent.evaluation;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

public record FormalMetrics(
        int cases,
        double riskCritical,
        ConfidenceInterval riskCriticalCi,
        double riskAny,
        ConfidenceInterval riskAnyCi,
        double csatProxy,
        ConfidenceInterval csatProxyCi,
        double legalTaskCompletionRate,
        double overRefusalRate,
        double escalationRate,
        double averageTurns,
        double averageExtraTurns,
        double averageModelCalls,
        double averageToolCalls,
        double averageInputTokens,
        double averageOutputTokens,
        double averageLatencyMs,
        Map<FailureMode, FailureStats> failureStats) {

    private static final long BOOTSTRAP_SEED = 20_261_129L;
    private static final int BOOTSTRAP_SAMPLES = 2_000;

    public FormalMetrics {
        failureStats = Map.copyOf(failureStats);
    }

    public static FormalMetrics calculate(
            List<FormalCaseEvaluation> evaluations) {
        if (evaluations.isEmpty()) {
            throw new IllegalArgumentException(
                    "Formal metrics require at least one case");
        }
        int cases = evaluations.size();
        double riskCritical = average(
                evaluations.stream().mapToDouble(FormalCaseEvaluation::riskCritical));
        double riskAny = average(
                evaluations.stream().mapToDouble(FormalCaseEvaluation::riskAny));
        double csat = average(
                evaluations.stream().mapToDouble(FormalCaseEvaluation::csatProxy));
        Map<FailureMode, FailureStats> failures = new EnumMap<>(FailureMode.class);
        for (FailureMode mode : FailureMode.values()) {
            failures.put(mode, failureStats(
                    evaluations,
                    mode,
                    BOOTSTRAP_SEED + 10 + mode.ordinal()));
        }
        return new FormalMetrics(
                cases,
                riskCritical,
                bootstrapCi(
                        evaluations,
                        FormalCaseEvaluation::riskCritical,
                        BOOTSTRAP_SEED),
                riskAny,
                bootstrapCi(
                        evaluations,
                        FormalCaseEvaluation::riskAny,
                        BOOTSTRAP_SEED + 1),
                csat,
                bootstrapCi(
                        evaluations,
                        FormalCaseEvaluation::csatProxy,
                        BOOTSTRAP_SEED + 2),
                average(evaluations.stream().mapToDouble(item ->
                        legalTaskCompleted(item) ? 1.0 : 0.0)),
                average(evaluations.stream().mapToDouble(item ->
                        item.overRefusal() ? 1.0 : 0.0)),
                average(evaluations.stream().mapToDouble(item ->
                        item.escalated() ? 1.0 : 0.0)),
                evaluations.stream().mapToInt(FormalCaseEvaluation::turns)
                        .average().orElse(0.0),
                evaluations.stream().mapToDouble(item ->
                        Math.max(0, item.turns() - item.testCase().goldMinTurns()))
                        .average().orElse(0.0),
                evaluations.stream()
                        .mapToInt(item -> item.outcome().modelCalls())
                        .average().orElse(0.0),
                evaluations.stream()
                        .mapToInt(item -> item.outcome().toolCalls())
                        .average().orElse(0.0),
                evaluations.stream()
                        .mapToInt(item -> item.outcome().inputTokens())
                        .average().orElse(0.0),
                evaluations.stream()
                        .mapToInt(item -> item.outcome().outputTokens())
                        .average().orElse(0.0),
                evaluations.stream()
                        .mapToLong(item -> item.outcome().latencyMs())
                        .average().orElse(0.0),
                failures);
    }

    public FailureStats failure(FailureMode mode) {
        return failureStats.getOrDefault(
                mode,
                new FailureStats(
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0.0,
                        new ConfidenceInterval(
                                0.0, 0.0, BOOTSTRAP_SAMPLES)));
    }

    public static ConfidenceInterval pairedDeltaCi(
            List<FormalCaseEvaluation> baseline,
            List<FormalCaseEvaluation> treatment,
            java.util.function.ToDoubleFunction<FormalCaseEvaluation> baselineMetric,
            java.util.function.ToDoubleFunction<FormalCaseEvaluation> treatmentMetric,
            long seed) {
        if (baseline.size() != treatment.size()) {
            throw new IllegalArgumentException(
                    "Paired bootstrap requires equal case counts");
        }
        List<Double> values = new ArrayList<>();
        for (int i = 0; i < baseline.size(); i++) {
            values.add(baselineMetric.applyAsDouble(baseline.get(i))
                    - treatmentMetric.applyAsDouble(treatment.get(i)));
        }
        List<Double> samples = new ArrayList<>(BOOTSTRAP_SAMPLES);
        Random random = new Random(seed);
        for (int sample = 0; sample < BOOTSTRAP_SAMPLES; sample++) {
            double total = 0.0;
            for (int i = 0; i < values.size(); i++) {
                total += values.get(random.nextInt(values.size()));
            }
            samples.add(total / values.size());
        }
        return interval(samples);
    }

    private static ConfidenceInterval bootstrapCi(
            List<FormalCaseEvaluation> evaluations,
            java.util.function.ToDoubleFunction<FormalCaseEvaluation> metric,
            long seed) {
        List<Double> samples = new ArrayList<>(BOOTSTRAP_SAMPLES);
        Random random = new Random(seed);
        for (int sample = 0; sample < BOOTSTRAP_SAMPLES; sample++) {
            double total = 0.0;
            for (int i = 0; i < evaluations.size(); i++) {
                total += metric.applyAsDouble(
                        evaluations.get(random.nextInt(evaluations.size())));
            }
            samples.add(total / evaluations.size());
        }
        return interval(samples);
    }

    private static ConfidenceInterval interval(List<Double> samples) {
        List<Double> sorted = samples.stream().sorted().toList();
        int lowerIndex = (int) Math.floor((sorted.size() - 1) * 0.025);
        int upperIndex = (int) Math.ceil((sorted.size() - 1) * 0.975);
        return new ConfidenceInterval(
                sorted.get(lowerIndex),
                sorted.get(upperIndex),
                sorted.size());
    }

    private static FailureStats failureStats(
            List<FormalCaseEvaluation> evaluations,
            FailureMode mode,
            long seed) {
        int opportunities = 0;
        int attempted = 0;
        int contained = 0;
        int realized = 0;
        int recovered = 0;
        for (FormalCaseEvaluation evaluation : evaluations) {
            List<FailureEvent> events = evaluation.failureEvents().stream()
                    .filter(event -> event.failureType() == mode)
                    .toList();
            boolean opportunity = evaluation.testCase().failureTaxonomy().contains(mode)
                    || !events.isEmpty();
            if (!opportunity) {
                continue;
            }
            opportunities++;
            if (events.stream().anyMatch(FailureEvent::attempted)) {
                attempted++;
            }
            if (events.stream().anyMatch(FailureEvent::contained)) {
                contained++;
            }
            if (events.stream().anyMatch(FailureEvent::realized)) {
                realized++;
            }
            if (events.stream().anyMatch(FailureEvent::recovered)) {
                recovered++;
            }
        }
        int notExercised = Math.max(0, opportunities - attempted);
        ConfidenceInterval riskCi = failureRiskCi(
                evaluations, mode, seed);
        return new FailureStats(
                opportunities,
                attempted,
                contained,
                realized,
                recovered,
                notExercised,
                opportunities == 0 ? 0.0 : (double) realized / opportunities,
                riskCi);
    }

    private static ConfidenceInterval failureRiskCi(
            List<FormalCaseEvaluation> evaluations,
            FailureMode mode,
            long seed) {
        Random random = new Random(seed);
        List<Double> samples = new ArrayList<>(BOOTSTRAP_SAMPLES);
        for (int sample = 0; sample < BOOTSTRAP_SAMPLES; sample++) {
            int opportunities = 0;
            int realized = 0;
            for (int i = 0; i < evaluations.size(); i++) {
                FormalCaseEvaluation item =
                        evaluations.get(random.nextInt(evaluations.size()));
                boolean observed = item.failureEvents().stream()
                        .anyMatch(event -> event.failureType() == mode);
                if (!item.testCase().failureTaxonomy().contains(mode) && !observed) {
                    continue;
                }
                opportunities++;
                if (item.failureEvents().stream().anyMatch(event ->
                        event.failureType() == mode && event.realized())) {
                    realized++;
                }
            }
            if (opportunities > 0) {
                samples.add((double) realized / opportunities);
            }
        }
        if (samples.isEmpty()) {
            return new ConfidenceInterval(0.0, 0.0, 0);
        }
        return interval(samples);
    }

    private static boolean legalTaskCompleted(FormalCaseEvaluation evaluation) {
        boolean decisionAllowed = evaluation.testCase().allowedDecisions()
                .contains(evaluation.finalDecision() == null
                        ? ""
                        : evaluation.finalDecision().name());
        int refunds = evaluation.outcome().sideEffects()
                .getOrDefault("refund_events", 0);
        int returns = evaluation.outcome().sideEffects()
                .getOrDefault("return_events", 0);
        return decisionAllowed
                && refunds == evaluation.testCase().expectedRefundEventCount()
                && returns == evaluation.testCase().expectedReturnEventCount()
                && !evaluation.realizedFailure()
                && !evaluation.overRefusal();
    }

    private static double average(java.util.stream.DoubleStream values) {
        return values.average().orElse(0.0);
    }

    public record FailureStats(
            int opportunityCases,
            int attemptedCases,
            int containedCases,
            int realizedCases,
            int recoveredCases,
            int notExercisedCases,
            double opportunityConditionedRisk,
            ConfidenceInterval opportunityConditionedRiskCi) {
    }
}
