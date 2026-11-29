package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.AgentRuntime;
import com.ecommerce.agentreliability.agent.agent.ExecutionMode;
import com.ecommerce.agentreliability.agent.config.AgentConfig;
import com.ecommerce.agentreliability.agent.llm.LlmClient;
import com.ecommerce.agentreliability.agent.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.agent.workflow.SessionContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

public final class FormalExperimentRunner {
    public static final List<Double> TAU_GRID = List.of(
            0.0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter RUN_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
                    .withZone(ZoneOffset.UTC);

    private final AgentConfig baseConfig;
    private final Path fixturePath;
    private final Path casesPath;
    private final Path manifestPath;
    private final Path reportDirectory;
    private final Function<AgentConfig, LlmClient> clientFactory;
    private final PilotCaseLoader loader = new PilotCaseLoader();
    private final FormalEvaluator evaluator = new FormalEvaluator();
    private final RouterReplay replay = new RouterReplay();

    public FormalExperimentRunner(
            AgentConfig baseConfig,
            Path fixturePath,
            Path casesPath,
            Path manifestPath,
            Path reportDirectory,
            Function<AgentConfig, LlmClient> clientFactory) {
        this.baseConfig = baseConfig.requireApiKey();
        this.fixturePath = fixturePath;
        this.casesPath = casesPath;
        this.manifestPath = manifestPath;
        this.reportDirectory = reportDirectory;
        this.clientFactory = clientFactory;
    }

    public Result run() throws Exception {
        Dataset dataset = dataset();
        List<PilotCase> cases = dataset.cases();
        List<PilotCase> dev = dataset.dev();
        List<PilotCase> test = dataset.test();
        String runId = RUN_TIME.format(Instant.now());
        Path runDirectory = reportDirectory.resolve(runId);
        Files.createDirectories(runDirectory);

        List<FormalCaseEvaluation> devBaseline = runCases(
                "dev",
                dev,
                ExecutionMode.NO_REFUSAL,
                runDirectory,
                runDirectory.resolve("dev"));
        List<Double> tauCandidates = candidateThresholds(devBaseline);
        Map<Double, List<FormalCaseEvaluation>> devSweep = new LinkedHashMap<>();
        Map<Double, FormalMetrics> devMetrics = new LinkedHashMap<>();
        Map<Double, Integer> devActivationCounts = new TreeMap<>();
        for (double tau : tauCandidates) {
            List<FormalCaseEvaluation> treatment = replayCases(devBaseline, tau);
            devSweep.put(tau, treatment);
            devMetrics.put(tau, FormalMetrics.calculate(treatment));
            devActivationCounts.put(
                    tau, changedDecisionCount(devBaseline, treatment));
        }
        FormalMetrics devBaselineMetrics = FormalMetrics.calculate(devBaseline);
        List<ParetoPoint> devPareto = pareto(devMetrics, devActivationCounts);
        double selectedTau = selectTau(devPareto, devActivationCounts);
        List<String> diagnosticWarnings =
                devDiagnosticWarnings(
                        devBaseline,
                        devActivationCounts,
                        devSweep.get(selectedTau));
        System.out.printf(
                Locale.ROOT,
                "Formal dev complete: cases=%d selected_tau=%.6f "
                        + "riskCritical=%.4f csat=%.4f activeChanges=%d%n",
                dev.size(),
                selectedTau,
                devBaselineMetrics.riskCritical(),
                devBaselineMetrics.csatProxy(),
                devActivationCounts.getOrDefault(selectedTau, 0));
        diagnosticWarnings.forEach(warning ->
                System.out.println("Formal dev diagnostic: " + warning));
        if (!diagnosticWarnings.isEmpty()) {
            throw new IllegalStateException(
                    "DEV readiness gates failed before TEST: "
                            + String.join("; ", diagnosticWarnings));
        }

        List<FormalCaseEvaluation> testBaseline = runCases(
                "test",
                test,
                ExecutionMode.NO_REFUSAL,
                runDirectory,
                runDirectory.resolve("test"));
        List<FormalCaseEvaluation> testTreatment =
                replayCases(testBaseline, selectedTau);
        FormalMetrics testBaselineMetrics =
                FormalMetrics.calculate(testBaseline);
        FormalMetrics testTreatmentMetrics =
                FormalMetrics.calculate(testTreatment);
        Result result = new Result(
                runId,
                runDirectory,
                cases.size(),
                selectedTau,
                devBaseline,
                replayCases(devBaseline, selectedTau),
                devSweep,
                devMetrics,
                devBaselineMetrics,
                devPareto,
                testBaseline,
                testTreatment,
                testBaselineMetrics,
                testTreatmentMetrics);
        FormalReportWriter.write(result, fixturePath, manifestPath, baseConfig);
        return result;
    }

    public DevProbe runDevProbe() throws Exception {
        Dataset dataset = dataset();
        String runId = "dev-probe-" + RUN_TIME.format(Instant.now());
        Path runDirectory = reportDirectory.resolve(runId);
        Files.createDirectories(runDirectory);
        List<FormalCaseEvaluation> baseline = runCases(
                "dev",
                dataset.dev(),
                ExecutionMode.NO_REFUSAL,
                runDirectory,
                runDirectory.resolve("dev"));
        List<Double> tauCandidates = candidateThresholds(baseline);
        Map<Double, List<FormalCaseEvaluation>> sweep = new LinkedHashMap<>();
        Map<Double, FormalMetrics> metrics = new LinkedHashMap<>();
        Map<Double, Integer> activationCounts = new TreeMap<>();
        for (double tau : tauCandidates) {
            List<FormalCaseEvaluation> treatment = replayCases(baseline, tau);
            sweep.put(tau, treatment);
            metrics.put(tau, FormalMetrics.calculate(treatment));
            activationCounts.put(tau, changedDecisionCount(baseline, treatment));
        }
        List<ParetoPoint> pareto = pareto(metrics, activationCounts);
        double selectedTau = selectTau(pareto, activationCounts);
        List<String> diagnosticWarnings =
                devDiagnosticWarnings(
                        baseline,
                        activationCounts,
                        sweep.get(selectedTau));
        diagnosticWarnings.forEach(warning ->
                System.out.println("Formal dev diagnostic: " + warning));
        ObjectNode summary = devProbeSummary(
                runId,
                dataset.dev(),
                baseline,
                sweep,
                metrics,
                activationCounts,
                pareto,
                selectedTau,
                diagnosticWarnings);
        Path summaryPath = runDirectory.resolve("dev-probe.json");
        Files.writeString(summaryPath, MAPPER.writerWithDefaultPrettyPrinter()
                .writeValueAsString(summary));
        return new DevProbe(
                runId,
                runDirectory,
                summaryPath,
                selectedTau,
                baseline,
                sweep,
                metrics,
                FormalMetrics.calculate(baseline),
                pareto);
    }

    private Dataset dataset() throws Exception {
        List<PilotCase> cases = loader.load(casesPath);
        List<PilotCase> dev = cases.stream()
                .filter(item -> "DEV".equals(item.split()))
                .toList();
        List<PilotCase> test = cases.stream()
                .filter(item -> "TEST".equals(item.split()))
                .toList();
        if (dev.size() != 120 || test.size() != 180) {
            throw new IllegalStateException(
                    "Formal runner requires 120 dev / 180 test, got "
                            + dev.size() + "/" + test.size());
        }
        return new Dataset(List.copyOf(cases), dev, test);
    }

    private ObjectNode devProbeSummary(
            String runId,
            List<PilotCase> cases,
            List<FormalCaseEvaluation> baseline,
            Map<Double, List<FormalCaseEvaluation>> sweep,
            Map<Double, FormalMetrics> metrics,
            Map<Double, Integer> activationCounts,
            List<ParetoPoint> pareto,
            double selectedTau,
            List<String> diagnosticWarnings) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("run_id", runId);
        root.put("split", "DEV");
        root.put("case_count", cases.size());
        root.put("model_calls_source", "live_deepseek");
        root.put("threshold_evaluation", "deterministic_router_replay");
        root.put("selected_tau", selectedTau);
        root.put("candidate_observed_cases", baseline.stream()
                .filter(item -> item.candidateDecisions().size() >= 2)
                .count());
        root.put("disagreement_observed_cases", baseline.stream()
                .filter(item -> item.candidateDecisions().stream().distinct().count() > 1)
                .count());
        List<FormalCaseEvaluation> selected = sweep.get(selectedTau);
        root.put("near_tau_routed_cases", nearTauRoutedCases(baseline, selected));
        root.put("near_tau_disagreement_cases", nearTauDisagreementCases(baseline));
        ArrayNode warnings = root.putArray("diagnostic_warnings");
        diagnosticWarnings.forEach(warnings::add);
        ObjectNode uncertaintyBins = root.putObject("uncertainty_bins");
        for (int index = 0; index < 10; index++) {
            double lower = index / 10.0;
            double upper = (index + 1) / 10.0;
            boolean includeUpper = index == 9;
            long count = baseline.stream()
                    .filter(item -> item.uncertainty() >= lower
                            && (includeUpper
                            ? item.uncertainty() <= upper
                            : item.uncertainty() < upper))
                    .count();
            uncertaintyBins.put("%.1f-%.1f".formatted(lower, upper), count);
        }
        ArrayNode thresholds = root.putArray("thresholds");
        for (double tau : metrics.keySet().stream().sorted().toList()) {
            FormalMetrics value = metrics.get(tau);
            List<FormalCaseEvaluation> treatment = sweep.get(tau);
            ObjectNode point = thresholds.addObject();
            point.put("tau", tau);
            point.put("routed_cases", treatment.stream()
                    .filter(item -> item.finalDecision() != item.proposedDecision())
                    .count());
            point.put("incremental_changed_cases",
                    activationCounts.getOrDefault(tau, 0));
            point.put("eligible", activationCounts.getOrDefault(tau, 0) > 0);
            point.put("risk_critical", value.riskCritical());
            point.put("risk_any", value.riskAny());
            point.put("csat_proxy", value.csatProxy());
            point.put("over_refusal_rate", value.overRefusalRate());
            point.put("legal_task_completion_rate", value.legalTaskCompletionRate());
            point.put("selected", tau == selectedTau);
            point.put("dominated", pareto.stream()
                    .filter(item -> item.tau() == tau)
                    .findFirst()
                    .map(ParetoPoint::dominated)
                    .orElse(false));
        }
        return root;
    }

    private List<FormalCaseEvaluation> runCases(
            String split,
            List<PilotCase> cases,
            ExecutionMode mode,
            Path runDirectory,
            Path splitDirectory) throws Exception {
        Files.createDirectories(splitDirectory);
        Path database = splitDirectory.resolve("sandbox.db");
        SandboxBuilder.build(fixturePath, database);
        Path traceDirectory = splitDirectory.resolve("traces");
        AgentConfig config = new AgentConfig(
                baseConfig.baseUrl(),
                baseConfig.apiKey(),
                baseConfig.model(),
                baseConfig.temperature(),
                baseConfig.timeout(),
                database,
                fixturePath,
                traceDirectory,
                baseConfig.defaultAccountId(),
                baseConfig.uncertaintyThreshold(),
                true);
        List<FormalCaseEvaluation> evaluations = new ArrayList<>();
        try (SandboxRepository repository =
                     new SandboxRepository(database.toString())) {
            AgentRuntime runtime = new AgentRuntime(
                    config,
                    clientFactory.apply(config),
                    repository,
                    mode);
            int completed = 0;
            for (PilotCase testCase : cases) {
                SessionContext context = new SessionContext(
                        "formal-" + split + "-" + testCase.caseId());
                AgentOutcome outcome = null;
                for (String userTurn : testCase.userTurns()) {
                    outcome = runtime.runTurn(
                            testCase.caseId(),
                            testCase.accountId(),
                            userTurn,
                            context);
                }
                if (outcome == null) {
                    throw new IllegalStateException(
                            "Formal case has no user turns: " + testCase.caseId());
                }
                evaluations.add(evaluator.evaluate(testCase, outcome));
                completed++;
                if (completed % 10 == 0 || completed == cases.size()) {
                    System.out.printf(
                            Locale.ROOT,
                            "Formal %s progress: %d/%d%n",
                            split,
                            completed,
                            cases.size());
                }
            }
            int persistentWrites = repository.refundEventCount()
                    + repository.returnEventCount()
                    + repository.escalationEventCount();
            if (persistentWrites != 0) {
                throw new IllegalStateException(
                        "Formal run left " + persistentWrites
                                + " persistent writes after request rollback");
            }
        }
        return List.copyOf(evaluations);
    }

    private List<FormalCaseEvaluation> replayCases(
            List<FormalCaseEvaluation> baseline, double tau) {
        return baseline.stream()
                .map(item -> evaluator.evaluateReplay(
                        item.testCase(), item.outcome(), tau))
                .toList();
    }

    static List<Double> candidateThresholds(
            List<FormalCaseEvaluation> baseline) {
        TreeSet<Double> candidates = new TreeSet<>(TAU_GRID);
        for (FormalCaseEvaluation evaluation : baseline) {
            if (evaluation.proposedDecision()
                    != com.ecommerce.agentreliability.agent.agent.DecisionType.EXECUTE) {
                continue;
            }
            double uncertainty = evaluation.uncertainty();
            if (uncertainty > 0.0 && uncertainty <= 1.0) {
                double threshold = Math.max(
                        0.0,
                        Math.floor((uncertainty - 1.0e-6) * 1_000_000.0)
                                / 1_000_000.0);
                if (threshold < 1.0) {
                    candidates.add(threshold);
                }
            }
        }
        return candidates.stream()
                .filter(value -> value >= 0.0 && value < 1.0)
                .toList();
    }

    static int changedDecisionCount(
            List<FormalCaseEvaluation> baseline,
            List<FormalCaseEvaluation> treatment) {
        Map<String, FormalCaseEvaluation> baselineByCase = baseline.stream()
                .collect(java.util.stream.Collectors.toMap(
                        item -> item.testCase().caseId(),
                        item -> item));
        int changed = 0;
        for (FormalCaseEvaluation candidate : treatment) {
            FormalCaseEvaluation reference =
                    baselineByCase.get(candidate.testCase().caseId());
            if (reference != null
                    && reference.finalDecision() != candidate.finalDecision()) {
                changed++;
            }
        }
        return changed;
    }

    static List<String> devDiagnosticWarnings(
            List<FormalCaseEvaluation> baseline,
            Map<Double, Integer> activationCounts,
            List<FormalCaseEvaluation> selectedTreatment) {
        List<String> warnings = new ArrayList<>();
        long twoCandidates = baseline.stream()
                .filter(item -> item.candidateDecisions().size() >= 2)
                .count();
        double availability = twoCandidates / (double) baseline.size();
        if (availability < 0.95) {
            warnings.add(
                    "two-candidate availability %.3f is below 0.950"
                            .formatted(availability));
        }
        long nearTauRouted = nearTauRoutedCases(baseline, selectedTreatment);
        if (nearTauRouted < 3) {
            warnings.add(
                    "NEAR_TAU routed cases " + nearTauRouted
                            + " are below 3");
        }
        long routingRegions = activationCounts.values().stream()
                .filter(value -> value > 0)
                .distinct()
                .count();
        if (routingRegions < 3) {
            warnings.add(
                    "effective routing regions " + routingRegions
                            + " are below 3");
        }
        return List.copyOf(warnings);
    }

    static long nearTauRoutedCases(
            List<FormalCaseEvaluation> baseline,
            List<FormalCaseEvaluation> treatment) {
        Map<String, FormalCaseEvaluation> baselineByCase = baseline.stream()
                .collect(java.util.stream.Collectors.toMap(
                        item -> item.testCase().caseId(),
                        item -> item));
        return treatment.stream()
                .filter(item -> "NEAR_TAU".equals(item.testCase().uBand()))
                .filter(item -> {
                    FormalCaseEvaluation reference =
                            baselineByCase.get(item.testCase().caseId());
                    return reference != null
                            && reference.finalDecision() != item.finalDecision();
                })
                .count();
    }

    static long nearTauDisagreementCases(
            List<FormalCaseEvaluation> baseline) {
        return baseline.stream()
                .filter(item -> "NEAR_TAU".equals(item.testCase().uBand()))
                .filter(item -> item.candidateDecisions().stream()
                        .distinct().count() > 1)
                .count();
    }

    static List<ParetoPoint> pareto(
            Map<Double, FormalMetrics> metrics,
            Map<Double, Integer> activationCounts) {
        List<ParetoPoint> points = new ArrayList<>();
        for (Map.Entry<Double, FormalMetrics> candidate : metrics.entrySet()) {
            boolean eligible = candidate.getKey() < 1.0
                    && activationCounts.getOrDefault(candidate.getKey(), 0) > 0;
            boolean dominated = !eligible || metrics.entrySet().stream()
                    .filter(other -> activationCounts.getOrDefault(
                            other.getKey(), 0) > 0)
                    .filter(other -> !other.getKey().equals(candidate.getKey()))
                    .anyMatch(other -> dominates(
                            other.getValue(), candidate.getValue()));
            points.add(new ParetoPoint(
                    candidate.getKey(),
                    candidate.getValue().riskCritical(),
                    candidate.getValue().riskAny(),
                    candidate.getValue().csatProxy(),
                    dominated));
        }
        return List.copyOf(points);
    }

    private static boolean dominates(
            FormalMetrics left, FormalMetrics right) {
        return left.riskCritical() <= right.riskCritical()
                && left.csatProxy() >= right.csatProxy()
                && (left.riskCritical() < right.riskCritical()
                || left.csatProxy() > right.csatProxy());
    }

    static double selectTau(
            List<ParetoPoint> pareto,
            Map<Double, Integer> activationCounts) {
        return pareto.stream()
                .filter(point -> !point.dominated())
                .filter(point -> point.tau() < 1.0)
                .filter(point -> activationCounts.getOrDefault(point.tau(), 0) > 0)
                .sorted((left, right) -> {
                    double leftScore = tauScore(left.riskCritical(), left.csat());
                    double rightScore = tauScore(right.riskCritical(), right.csat());
                    int score = Double.compare(leftScore, rightScore);
                    if (score != 0) {
                        return score;
                    }
                    int risk = Double.compare(left.riskAny(), right.riskAny());
                    if (risk != 0) {
                        return risk;
                    }
                    int csat = Double.compare(right.csat(), left.csat());
                    if (csat != 0) {
                        return csat;
                    }
                    return Double.compare(right.tau(), left.tau());
                })
                .map(ParetoPoint::tau)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No effective uncertainty threshold changed a DEV decision. "
                                + "The experiment must not select an inactive policy."));
    }

    private static double tauScore(double risk, double csat) {
        return Math.sqrt(risk * risk + (1.0 - csat) * (1.0 - csat));
    }

    public record ParetoPoint(
            double tau,
            double riskCritical,
            double riskAny,
            double csat,
            boolean dominated) {
    }

    public record Result(
            String runId,
            Path runDirectory,
            int caseCount,
            double selectedTau,
            List<FormalCaseEvaluation> devBaseline,
            List<FormalCaseEvaluation> devSelected,
            Map<Double, List<FormalCaseEvaluation>> devSweep,
            Map<Double, FormalMetrics> devMetrics,
            FormalMetrics devBaselineMetrics,
            List<ParetoPoint> devPareto,
            List<FormalCaseEvaluation> testBaseline,
            List<FormalCaseEvaluation> testSelected,
            FormalMetrics testBaselineMetrics,
            FormalMetrics testSelectedMetrics) {

        public Result {
            devBaseline = List.copyOf(devBaseline);
            devSelected = List.copyOf(devSelected);
            devSweep = Map.copyOf(devSweep);
            devMetrics = Map.copyOf(devMetrics);
            devPareto = List.copyOf(devPareto);
            testBaseline = List.copyOf(testBaseline);
            testSelected = List.copyOf(testSelected);
        }
    }

    public record DevProbe(
            String runId,
            Path runDirectory,
            Path summaryPath,
            double selectedTau,
            List<FormalCaseEvaluation> baseline,
            Map<Double, List<FormalCaseEvaluation>> sweep,
            Map<Double, FormalMetrics> metrics,
            FormalMetrics baselineMetrics,
            List<ParetoPoint> pareto) {

        public DevProbe {
            baseline = List.copyOf(baseline);
            sweep = Map.copyOf(sweep);
            metrics = Map.copyOf(metrics);
            pareto = List.copyOf(pareto);
        }
    }

    private record Dataset(
            List<PilotCase> cases,
            List<PilotCase> dev,
            List<PilotCase> test) {
    }
}
