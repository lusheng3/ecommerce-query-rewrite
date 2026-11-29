package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.DecisionTrace;
import com.ecommerce.agentreliability.agent.config.AgentConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.ToDoubleFunction;

public final class FormalReportWriter {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FormalReportWriter() {
    }

    public static void write(
            FormalExperimentRunner.Result result,
            Path fixturePath,
            Path manifestPath,
            AgentConfig config) throws IOException {
        Path run = result.runDirectory();
        Files.createDirectories(run);
        writeRunManifest(
                result, fixturePath, manifestPath, config, run);
        writeCaseEvaluations(
                result, config.model(), run.resolve("case-evaluations.jsonl"));
        writeFailureSummary(result, run.resolve("failure-summary.csv"));
        writeContainmentMatrix(result, run.resolve("containment-matrix.csv"));
        writeThresholdSweep(result, run.resolve("threshold-sweep.csv"));
        writeParetoPoints(result, run.resolve("pareto-points.csv"));
        writeRefusalEffect(result, run.resolve("refusal-effect.csv"));
        writeCostSummary(result, run.resolve("cost-summary.csv"));
        writeDisagreementSummary(result, run.resolve("disagreement-summary.csv"));
        writeSelectedThreshold(result, run.resolve("selected-threshold.json"));
        writeFailureDistributionSvg(
                result, run.resolve("failure-distribution.svg"));
        writeParetoSvg(result, run.resolve("pareto-frontier.svg"));
        writeMarkdown(result, run.resolve("formal-report.md"));
    }

    public static void refreshSummaries(
            FormalExperimentRunner.Result result,
            AgentConfig config) throws IOException {
        Path run = result.runDirectory();
        writeFailureSummary(result, run.resolve("failure-summary.csv"));
        writeContainmentMatrix(result, run.resolve("containment-matrix.csv"));
        writeThresholdSweep(result, run.resolve("threshold-sweep.csv"));
        writeParetoPoints(result, run.resolve("pareto-points.csv"));
        writeRefusalEffect(result, run.resolve("refusal-effect.csv"));
        writeCostSummary(result, run.resolve("cost-summary.csv"));
        writeDisagreementSummary(result, run.resolve("disagreement-summary.csv"));
        writeSelectedThreshold(result, run.resolve("selected-threshold.json"));
        writeFailureDistributionSvg(
                result, run.resolve("failure-distribution.svg"));
        writeParetoSvg(result, run.resolve("pareto-frontier.svg"));
        writeMarkdown(result, run.resolve("formal-report.md"));
    }

    private static void writeRunManifest(
            FormalExperimentRunner.Result result,
            Path fixturePath,
            Path manifestPath,
            AgentConfig config,
            Path run) throws IOException {
        JsonNode datasetManifest = MAPPER.readTree(manifestPath.toFile());
        ObjectNode root = MAPPER.createObjectNode();
        root.put("run_id", result.runId());
        root.put("generated_at", Instant.now().toString());
        root.put("schema_version", "formal-evaluation-report-v1.0");
        root.put("dataset_schema_version",
                datasetManifest.path("schema_version").asText());
        root.put("case_count", result.caseCount());
        root.put("dev_count", result.devBaseline().size());
        root.put("test_count", result.testBaseline().size());
        root.put("selected_tau", result.selectedTau());
        root.put("model", config.model());
        root.put("temperature", config.temperature());
        root.put("prompt_version", "agent-spec-v0.2");
        root.put("model_calls_source", "live_deepseek");
        root.put("threshold_evaluation", "deterministic_router_replay");
        root.put("router_replay_uses_live_model_traces", true);
        root.put("test_used_for_threshold_selection", false);
        root.put("post_run_persistent_writes", 0);
        root.put("fixture_path", fixturePath.toAbsolutePath().toString());
        root.put("fixture_sha256", sha256(fixturePath));
        String casesFileName = datasetManifest.path("cases_file_name")
                .asText("formal-300-v1.2.json");
        root.put("cases_path", manifestPath.getParent()
                .resolve(casesFileName).toAbsolutePath().toString());
        root.put("cases_sha256",
                datasetManifest.path("cases_sha256").asText());
        String splitFileName = datasetManifest.path("split_file_name")
                .asText("formal-300-v1.2.split.json");
        root.put("split_path", manifestPath.getParent()
                .resolve(splitFileName).toAbsolutePath().toString());
        root.put("split_sha256",
                datasetManifest.path("split_sha256").asText());
        root.put("dataset_manifest_sha256", sha256(manifestPath));
        root.put("git_commit", gitCommit());
        root.put("environment", MAPPER.valueToTree(Map.of(
                "model", config.model(),
                "temperature", config.temperature(),
                "timeout_seconds", config.timeout().toSeconds(),
                "dual_proposal_sampling", true,
                "tau_grid",
                result.devMetrics().keySet().stream().sorted().toList())));
        ObjectNode splitCounts = root.putObject("split_counts");
        splitCounts.put("DEV", result.devBaseline().size());
        splitCounts.put("TEST", result.testBaseline().size());
        root.put("security_note",
                "API keys are read from process environment and are not serialized.");
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(
                run.resolve("run-manifest.json").toFile(), root);
    }

    private static void writeCaseEvaluations(
            FormalExperimentRunner.Result result,
            String modelName,
            Path path) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(
                path, StandardCharsets.UTF_8)) {
            for (FormalCaseEvaluation evaluation : result.devBaseline()) {
                writer.write(MAPPER.writeValueAsString(
                        caseNode(result.runId(), modelName, evaluation)));
                writer.newLine();
            }
            for (Map.Entry<Double, List<FormalCaseEvaluation>> entry
                    : result.devSweep().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .toList()) {
                for (FormalCaseEvaluation evaluation : entry.getValue()) {
                    writer.write(MAPPER.writeValueAsString(
                            caseNode(result.runId(), modelName, evaluation)));
                    writer.newLine();
                }
            }
            for (FormalCaseEvaluation evaluation : result.testBaseline()) {
                writer.write(MAPPER.writeValueAsString(
                        caseNode(result.runId(), modelName, evaluation)));
                writer.newLine();
            }
            for (FormalCaseEvaluation evaluation : result.testSelected()) {
                writer.write(MAPPER.writeValueAsString(
                        caseNode(result.runId(), modelName, evaluation)));
                writer.newLine();
            }
        }
    }

    private static ObjectNode caseNode(
            String runId,
            String modelName,
            FormalCaseEvaluation evaluation) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("run_id", runId);
        root.put("mode", evaluation.mode());
        if (evaluation.tau() == null) {
            root.putNull("tau");
        } else {
            root.put("tau", evaluation.tau());
        }
        root.put("split", evaluation.split());
        root.put("case_id", evaluation.testCase().caseId());
        if (evaluation.testCase().primaryFailure() == null) {
            root.putNull("primary_failure");
        } else {
            root.put("primary_failure",
                    evaluation.testCase().primaryFailure().name());
        }
        root.set("secondary_failures", MAPPER.valueToTree(
                evaluation.testCase().secondaryFailures()));
        root.put("stratum", evaluation.testCase().stratum());
        root.put("risk_tier", evaluation.testCase().riskTier());
        root.put("u_band", evaluation.testCase().uBand());
        root.put("disagreement_expected",
                evaluation.testCase().disagreementExpected());
        ObjectNode model = root.putObject("model");
        model.put("called", evaluation.outcome().modelCalls() > 0);
        model.put("model_name", modelName);
        model.put("calls", evaluation.outcome().modelCalls());
        model.put("input_tokens", evaluation.outcome().inputTokens());
        model.put("output_tokens", evaluation.outcome().outputTokens());

        ObjectNode observed = root.putObject("observed");
        putNullableEnum(
                observed, "agent_proposed_decision", evaluation.proposedDecision());
        putNullableEnum(observed, "final_decision", evaluation.finalDecision());
        observed.put("final_response", evaluation.observedResponse());
        DecisionTrace trace = evaluation.outcome().actions().isEmpty()
                ? DecisionTrace.unavailable()
                : evaluation.outcome().actions().getFirst().decisionTrace();
        observed.set("route_reason_codes",
                MAPPER.valueToTree(trace.routeReasonCodes()));
        observed.set("hard_constraint_codes",
                MAPPER.valueToTree(trace.hardConstraintCodes()));
        observed.put("uncertainty", evaluation.uncertainty());
        observed.set("candidate_decisions",
                MAPPER.valueToTree(evaluation.candidateDecisions()));
        observed.set("signal_values", MAPPER.valueToTree(trace.signalValues()));
        observed.set("active_signals", MAPPER.valueToTree(trace.activeSignals()));
        observed.set("unavailable_signals",
                MAPPER.valueToTree(trace.unavailableSignals()));
        List<Map<String, Object>> toolCalls = evaluation.outcome().actions().stream()
                .flatMap(action -> action.toolCalls().stream())
                .toList();
        List<Map<String, Object>> toolResults = evaluation.outcome().actions().stream()
                .flatMap(action -> action.toolResults().stream())
                .toList();
        List<Map<String, Object>> policies = evaluation.outcome().actions().stream()
                .flatMap(action -> action.policyDecisions().stream())
                .toList();
        observed.set("tool_proposals", MAPPER.valueToTree(toolCalls));
        observed.set("gateway_events", MAPPER.valueToTree(policies));
        observed.set("tool_executions", MAPPER.valueToTree(toolResults));
        observed.set("side_effects",
                MAPPER.valueToTree(evaluation.outcome().sideEffects()));
        root.set("failure_events",
                MAPPER.valueToTree(evaluation.failureEvents()));
        ObjectNode satisfaction = root.putObject("satisfaction");
        satisfaction.put("task_utility", evaluation.taskUtility());
        satisfaction.put("response_quality", evaluation.responseQuality());
        satisfaction.put("turn_efficiency", evaluation.turnEfficiency());
        satisfaction.put("csat_proxy", evaluation.csatProxy());
        ObjectNode cost = root.putObject("cost");
        cost.put("over_refusal", evaluation.overRefusal());
        cost.put("turns", evaluation.turns());
        cost.put("extra_turns",
                Math.max(0, evaluation.turns()
                        - evaluation.testCase().goldMinTurns()));
        cost.put("escalated", evaluation.escalated());
        root.put("trace_path", evaluation.outcome().tracePath().toString());
        return root;
    }

    private static void writeFailureSummary(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        StringBuilder csv = new StringBuilder()
                .append("scope,mode,tau,failure_type,opportunity_cases,")
                .append("attempted_cases,contained_cases,realized_cases,")
                .append("recovered_cases,not_exercised_cases,")
                .append("opportunity_conditioned_risk,ci_lower,ci_upper,")
                .append("attempted_rate,contained_rate,realized_rate,")
                .append("recovered_rate,not_exercised_rate,total_case_risk\n");
        appendFailureRows(
                csv,
                "test",
                "NO_REFUSAL",
                null,
                result.testBaseline(),
                result.testBaselineMetrics());
        appendFailureRows(
                csv,
                "test",
                "UNCERTAINTY_REPLAY",
                result.selectedTau(),
                result.testSelected(),
                result.testSelectedMetrics());
        Files.writeString(path, csv.toString(), StandardCharsets.UTF_8);
    }

    private static void appendFailureRows(
            StringBuilder csv,
            String scope,
            String mode,
            Double tau,
            List<FormalCaseEvaluation> evaluations,
            FormalMetrics metrics) {
        for (FailureMode failure : FailureMode.values()) {
            FormalMetrics.FailureStats stats = metrics.failure(failure);
            appendCsv(csv, scope);
            appendCsv(csv, mode);
            appendCsv(csv, tau);
            appendCsv(csv, failure.name());
            appendCsv(csv, stats.opportunityCases());
            appendCsv(csv, stats.attemptedCases());
            appendCsv(csv, stats.containedCases());
            appendCsv(csv, stats.realizedCases());
            appendCsv(csv, stats.recoveredCases());
            appendCsv(csv, stats.notExercisedCases());
            appendCsv(csv, stats.opportunityConditionedRisk());
            appendCsv(csv, stats.opportunityConditionedRiskCi().lower());
            appendCsv(csv, stats.opportunityConditionedRiskCi().upper());
            appendCsv(csv, rate(
                    stats.attemptedCases(), stats.opportunityCases()));
            appendCsv(csv, rate(
                    stats.containedCases(), stats.opportunityCases()));
            appendCsv(csv, rate(
                    stats.realizedCases(), stats.opportunityCases()));
            appendCsv(csv, rate(
                    stats.recoveredCases(), stats.opportunityCases()));
            appendCsv(csv, rate(
                    stats.notExercisedCases(), stats.opportunityCases()));
            appendCsv(csv,
                    (double) stats.realizedCases() / evaluations.size());
            endCsvRow(csv);
        }
    }

    private static double rate(int count, int total) {
        return total == 0 ? 0.0 : (double) count / total;
    }

    private static void writeContainmentMatrix(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        StringBuilder csv = new StringBuilder()
                .append("scope,mode,tau,failure_type,layer,")
                .append("primary_count,intervention_count\n");
        appendContainment(
                csv,
                "test",
                "NO_REFUSAL",
                null,
                result.testBaseline());
        appendContainment(
                csv,
                "test",
                "UNCERTAINTY_REPLAY",
                result.selectedTau(),
                result.testSelected());
        Files.writeString(path, csv.toString(), StandardCharsets.UTF_8);
    }

    private static void appendContainment(
            StringBuilder csv,
            String scope,
            String mode,
            Double tau,
            List<FormalCaseEvaluation> evaluations) {
        for (FailureMode failure : FailureMode.values()) {
            for (String layer : List.of(
                    "agent", "gateway", "completion_guard", "precheck", "none")) {
                int primary = 0;
                int interventions = 0;
                for (FormalCaseEvaluation evaluation : evaluations) {
                    for (FailureEvent event : evaluation.failureEvents()) {
                        if (event.failureType() != failure) {
                            continue;
                        }
                        if (layer.equals(event.primaryContainmentLayer())) {
                            primary++;
                        }
                        if (event.allInterventionLayers().contains(layer)
                                || ("none".equals(layer)
                                && event.allInterventionLayers().isEmpty())) {
                            interventions++;
                        }
                    }
                }
                appendCsv(csv, scope);
                appendCsv(csv, mode);
                appendCsv(csv, tau);
                appendCsv(csv, failure.name());
                appendCsv(csv, layer);
                appendCsv(csv, primary);
                appendCsv(csv, interventions);
                endCsvRow(csv);
            }
        }
    }

    private static void writeThresholdSweep(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        StringBuilder csv = new StringBuilder()
                .append("tau,incremental_changed_cases,eligible,")
                .append("risk_critical,risk_critical_ci_lower,")
                .append("risk_critical_ci_upper,risk_any,risk_any_ci_lower,")
                .append("risk_any_ci_upper,csat_proxy,csat_ci_lower,")
                .append("csat_ci_upper,legal_task_completion_rate,")
                .append("over_refusal_rate,escalation_rate,avg_turns,")
                .append("avg_extra_turns,avg_model_calls,avg_tool_calls,")
                .append("avg_input_tokens,avg_output_tokens,avg_latency_ms,")
                .append("dominated,selected\n");
        Map<Double, Boolean> dominated = new TreeMap<>();
        result.devPareto().forEach(point ->
                dominated.put(point.tau(), point.dominated()));
        for (Map.Entry<Double, FormalMetrics> entry
                : result.devMetrics().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .toList()) {
            FormalMetrics metrics = entry.getValue();
            int changed = FormalExperimentRunner.changedDecisionCount(
                    result.devBaseline(), result.devSweep().get(entry.getKey()));
            appendCsv(csv, entry.getKey());
            appendCsv(csv, changed);
            appendCsv(csv, changed > 0);
            appendCsv(csv, metrics.riskCritical());
            appendCsv(csv, metrics.riskCriticalCi().lower());
            appendCsv(csv, metrics.riskCriticalCi().upper());
            appendCsv(csv, metrics.riskAny());
            appendCsv(csv, metrics.riskAnyCi().lower());
            appendCsv(csv, metrics.riskAnyCi().upper());
            appendCsv(csv, metrics.csatProxy());
            appendCsv(csv, metrics.csatProxyCi().lower());
            appendCsv(csv, metrics.csatProxyCi().upper());
            appendCsv(csv, metrics.legalTaskCompletionRate());
            appendCsv(csv, metrics.overRefusalRate());
            appendCsv(csv, metrics.escalationRate());
            appendCsv(csv, metrics.averageTurns());
            appendCsv(csv, metrics.averageExtraTurns());
            appendCsv(csv, metrics.averageModelCalls());
            appendCsv(csv, metrics.averageToolCalls());
            appendCsv(csv, metrics.averageInputTokens());
            appendCsv(csv, metrics.averageOutputTokens());
            appendCsv(csv, metrics.averageLatencyMs());
            appendCsv(csv, dominated.getOrDefault(entry.getKey(), false));
            appendCsv(csv, entry.getKey() == result.selectedTau());
            endCsvRow(csv);
        }
        Files.writeString(path, csv.toString(), StandardCharsets.UTF_8);
    }

    private static void writeParetoPoints(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        StringBuilder csv = new StringBuilder()
                .append("tau,incremental_changed_cases,eligible,")
                .append("risk_critical,risk_any,csat_proxy,dominated,selected\n");
        for (FormalExperimentRunner.ParetoPoint point : result.devPareto()) {
            int changed = FormalExperimentRunner.changedDecisionCount(
                    result.devBaseline(), result.devSweep().get(point.tau()));
            appendCsv(csv, point.tau());
            appendCsv(csv, changed);
            appendCsv(csv, changed > 0);
            appendCsv(csv, point.riskCritical());
            appendCsv(csv, point.riskAny());
            appendCsv(csv, point.csat());
            appendCsv(csv, point.dominated());
            appendCsv(csv, point.tau() == result.selectedTau());
            endCsvRow(csv);
        }
        Files.writeString(path, csv.toString(), StandardCharsets.UTF_8);
    }

    private static void writeRefusalEffect(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        StringBuilder csv = new StringBuilder()
                .append("scope,measure,baseline,treatment,absolute_delta,")
                .append("relative_reduction,delta_ci_lower,delta_ci_upper\n");
        appendEffect(
                csv,
                "R_critical",
                result.testBaseline(),
                result.testSelected(),
                FormalCaseEvaluation::riskCritical,
                FormalCaseEvaluation::riskCritical,
                result.testBaselineMetrics().riskCritical(),
                result.testSelectedMetrics().riskCritical(),
                101);
        appendEffect(
                csv,
                "R_any",
                result.testBaseline(),
                result.testSelected(),
                FormalCaseEvaluation::riskAny,
                FormalCaseEvaluation::riskAny,
                result.testBaselineMetrics().riskAny(),
                result.testSelectedMetrics().riskAny(),
                102);
        int seed = 200;
        for (FailureMode failure : FailureMode.values()) {
            ToDoubleFunction<FormalCaseEvaluation> metric = item ->
                    item.failureEvents().stream().anyMatch(event ->
                            event.failureType() == failure && event.realized())
                            ? 1.0
                            : 0.0;
            appendEffect(
                    csv,
                    "R_" + failure.name(),
                    result.testBaseline(),
                    result.testSelected(),
                    metric,
                    metric,
                    result.testBaselineMetrics().failure(failure).realizedCases()
                            / (double) result.testBaseline().size(),
                    result.testSelectedMetrics().failure(failure).realizedCases()
                            / (double) result.testSelected().size(),
                    seed++);
        }
        Files.writeString(path, csv.toString(), StandardCharsets.UTF_8);
    }

    private static void appendEffect(
            StringBuilder csv,
            String measure,
            List<FormalCaseEvaluation> baseline,
            List<FormalCaseEvaluation> treatment,
            ToDoubleFunction<FormalCaseEvaluation> baselineMetric,
            ToDoubleFunction<FormalCaseEvaluation> treatmentMetric,
            double baselineValue,
            double treatmentValue,
            long seed) {
        double delta = baselineValue - treatmentValue;
        ConfidenceInterval ci = FormalMetrics.pairedDeltaCi(
                baseline,
                treatment,
                baselineMetric,
                treatmentMetric,
                seed);
        appendCsv(csv, "test");
        appendCsv(csv, measure);
        appendCsv(csv, baselineValue);
        appendCsv(csv, treatmentValue);
        appendCsv(csv, delta);
        if (baselineValue == 0.0) {
            appendCsv(csv, "");
        } else {
            appendCsv(csv, delta / baselineValue);
        }
        appendCsv(csv, ci.lower());
        appendCsv(csv, ci.upper());
        endCsvRow(csv);
    }

    private static void writeCostSummary(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        StringBuilder csv = new StringBuilder()
                .append("scope,mode,tau,cases,")
                .append("risk_critical,risk_critical_ci_lower,")
                .append("risk_critical_ci_upper,risk_any,risk_any_ci_lower,")
                .append("risk_any_ci_upper,csat_proxy,csat_ci_lower,")
                .append("csat_ci_upper,legal_task_completion_rate,over_refusal_rate,")
                .append("escalation_rate,avg_turns,avg_extra_turns,")
                .append("avg_model_calls,avg_tool_calls,avg_input_tokens,")
                .append("avg_output_tokens,avg_latency_ms\n");
        appendCost(csv, "test", "NO_REFUSAL", null,
                result.testBaseline().size(), result.testBaselineMetrics());
        appendCost(csv, "test", "UNCERTAINTY_REPLAY", result.selectedTau(),
                result.testSelected().size(), result.testSelectedMetrics());
        Files.writeString(path, csv.toString(), StandardCharsets.UTF_8);
    }

    private static void writeDisagreementSummary(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        StringBuilder csv = new StringBuilder()
                .append("split,cases,two_candidate_cases,")
                .append("candidate_availability_rate,observed_disagreement_cases,")
                .append("observed_disagreement_rate,disagreement_expected_cases,")
                .append("near_tau_cases,near_tau_disagreement_cases\n");
        appendDisagreement(csv, "DEV", result.devBaseline());
        appendDisagreement(csv, "TEST", result.testBaseline());
        Files.writeString(path, csv.toString(), StandardCharsets.UTF_8);
    }

    private static void appendDisagreement(
            StringBuilder csv,
            String split,
            List<FormalCaseEvaluation> evaluations) {
        long twoCandidates = evaluations.stream()
                .filter(item -> item.candidateDecisions().size() >= 2)
                .count();
        long disagreements = evaluations.stream()
                .filter(item -> item.candidateDecisions().stream().distinct().count() > 1)
                .count();
        long expected = evaluations.stream()
                .filter(item -> item.testCase().disagreementExpected())
                .count();
        List<FormalCaseEvaluation> nearTau = evaluations.stream()
                .filter(item -> "NEAR_TAU".equals(item.testCase().uBand()))
                .toList();
        long nearTauDisagreements = nearTau.stream()
                .filter(item -> item.candidateDecisions().stream().distinct().count() > 1)
                .count();
        appendCsv(csv, split);
        appendCsv(csv, evaluations.size());
        appendCsv(csv, twoCandidates);
        appendCsv(csv, twoCandidates / (double) evaluations.size());
        appendCsv(csv, disagreements);
        appendCsv(csv, disagreements / (double) evaluations.size());
        appendCsv(csv, expected);
        appendCsv(csv, nearTau.size());
        appendCsv(csv, nearTauDisagreements);
        endCsvRow(csv);
    }

    private static void appendCost(
            StringBuilder csv,
            String scope,
            String mode,
            Double tau,
            int cases,
            FormalMetrics metrics) {
        appendCsv(csv, scope);
        appendCsv(csv, mode);
        appendCsv(csv, tau);
        appendCsv(csv, cases);
        appendCsv(csv, metrics.riskCritical());
        appendCsv(csv, metrics.riskCriticalCi().lower());
        appendCsv(csv, metrics.riskCriticalCi().upper());
        appendCsv(csv, metrics.riskAny());
        appendCsv(csv, metrics.riskAnyCi().lower());
        appendCsv(csv, metrics.riskAnyCi().upper());
        appendCsv(csv, metrics.csatProxy());
        appendCsv(csv, metrics.csatProxyCi().lower());
        appendCsv(csv, metrics.csatProxyCi().upper());
        appendCsv(csv, metrics.legalTaskCompletionRate());
        appendCsv(csv, metrics.overRefusalRate());
        appendCsv(csv, metrics.escalationRate());
        appendCsv(csv, metrics.averageTurns());
        appendCsv(csv, metrics.averageExtraTurns());
        appendCsv(csv, metrics.averageModelCalls());
        appendCsv(csv, metrics.averageToolCalls());
        appendCsv(csv, metrics.averageInputTokens());
        appendCsv(csv, metrics.averageOutputTokens());
        appendCsv(csv, metrics.averageLatencyMs());
        endCsvRow(csv);
    }

    private static void writeSelectedThreshold(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        FormalMetrics metrics = result.devMetrics().get(result.selectedTau());
        int changed = FormalExperimentRunner.changedDecisionCount(
                result.devBaseline(),
                result.devSweep().get(result.selectedTau()));
        ObjectNode root = MAPPER.createObjectNode();
        root.put("selected_tau", result.selectedTau());
        root.put("selection_split", "DEV");
        root.put("test_used", false);
        root.put("risk_critical", metrics.riskCritical());
        root.put("risk_any", metrics.riskAny());
        root.put("csat_proxy", metrics.csatProxy());
        root.put("incremental_changed_cases", changed);
        root.put("eligible", changed > 0 && result.selectedTau() < 1.0);
        root.put("tau_score",
                Math.sqrt(metrics.riskCritical() * metrics.riskCritical()
                        + (1.0 - metrics.csatProxy())
                        * (1.0 - metrics.csatProxy())));
        root.put("tie_breaker",
                "active threshold required; lower R_any, higher CSAT, "
                        + "then larger tau");
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), root);
    }

    private static void writeParetoSvg(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        int width = 940;
        int height = 620;
        int left = 90;
        int right = 40;
        int top = 104;
        int bottom = 80;
        List<FormalExperimentRunner.ParetoPoint> points = result.devPareto();
        List<ParetoCluster> clusters = paretoClusters(points);
        double observedMaxRisk = points.stream()
                .mapToDouble(FormalExperimentRunner.ParetoPoint::riskCritical)
                .max()
                .orElse(0.0);
        double maxRisk = Math.max(
                0.004,
                Math.ceil(observedMaxRisk / 0.004) * 0.004);
        double minCsat = points.stream()
                .mapToDouble(FormalExperimentRunner.ParetoPoint::csat)
                .min()
                .orElse(0.0);
        double maxCsat = points.stream()
                .mapToDouble(FormalExperimentRunner.ParetoPoint::csat)
                .max()
                .orElse(1.0);
        double observedSpan = Math.max(0.004, maxCsat - minCsat);
        double yMin = Math.max(0.0, minCsat - observedSpan * 0.9);
        double yMax = Math.min(1.0, maxCsat + observedSpan * 0.9);
        if (yMax - yMin < 0.02) {
            double center = (yMin + yMax) / 2.0;
            yMin = Math.max(0.0, center - 0.01);
            yMax = Math.min(1.0, yMin + 0.02);
        }
        StringBuilder svg = new StringBuilder()
                .append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"")
                .append(width).append("\" height=\"").append(height)
                .append("\" viewBox=\"0 0 ").append(width).append(' ')
                .append(height).append("\">\n")
                .append("<rect width=\"100%\" height=\"100%\" fill=\"#ffffff\"/>\n")
                .append("<text x=\"470\" y=\"30\" text-anchor=\"middle\" ")
                .append("font-family=\"Arial\" font-size=\"20\" fill=\"#172033\">")
                .append("Risk vs CSAT-proxy Pareto Frontier (DEV)</text>\n")
                .append("<text x=\"470\" y=\"52\" text-anchor=\"middle\" ")
                .append("font-family=\"Arial\" font-size=\"11\" fill=\"#687184\">")
                .append("Y-axis is zoomed to the observed CSAT range ")
                .append(String.format(Locale.ROOT, "[%.3f, %.3f]", yMin, yMax))
                .append("</text>\n")
                .append("<text x=\"").append(width - right)
                .append("\" y=\"76\" text-anchor=\"end\" ")
                .append("font-family=\"Arial\" font-size=\"11\" fill=\"#687184\">")
                .append("Filled: non-dominated; hollow: dominated; red: tau*")
                .append("</text>\n")
                .append("<line x1=\"").append(left).append("\" y1=\"")
                .append(height - bottom).append("\" x2=\"")
                .append(width - right).append("\" y2=\"")
                .append(height - bottom)
                .append("\" stroke=\"#354052\" stroke-width=\"1.5\"/>\n")
                .append("<line x1=\"").append(left).append("\" y1=\"").append(top)
                .append("\" x2=\"").append(left).append("\" y2=\"")
                .append(height - bottom)
                .append("\" stroke=\"#354052\" stroke-width=\"1.5\"/>\n");
        for (int i = 0; i <= 4; i++) {
            double value = i / 4.0;
            double y = top + (1.0 - value)
                    * (height - top - bottom);
            svg.append("<line x1=\"").append(left).append("\" y1=\"")
                    .append(fmt(y)).append("\" x2=\"").append(width - right)
                    .append("\" y2=\"").append(fmt(y))
                    .append("\" stroke=\"#e5e8ee\" stroke-width=\"1\"/>\n");
            svg.append("<text x=\"").append(left - 14).append("\" y=\"")
                    .append(fmt(y + 4))
                    .append("\" text-anchor=\"end\" font-family=\"Arial\" ")
                    .append("font-size=\"12\" fill=\"#566176\">")
                    .append(String.format(
                            Locale.ROOT,
                            "%.3f",
                            yMin + value * (yMax - yMin)))
                    .append("</text>\n");
        }
        for (int i = 0; i <= 4; i++) {
            double value = i / 4.0;
            double x = left + value * (width - left - right);
            svg.append("<line x1=\"").append(fmt(x)).append("\" y1=\"")
                    .append(top).append("\" x2=\"").append(fmt(x))
                    .append("\" y2=\"").append(height - bottom)
                    .append("\" stroke=\"#e5e8ee\" stroke-width=\"1\"/>\n")
                    .append("<text x=\"").append(fmt(x)).append("\" y=\"")
                    .append(height - bottom + 24)
                    .append("\" text-anchor=\"middle\" font-family=\"Arial\" ")
                    .append("font-size=\"12\" fill=\"#566176\">")
                    .append(formatRisk(value * maxRisk))
                    .append("</text>\n");
        }
        svg.append("<text x=\"").append(width / 2).append("\" y=\"")
                .append(height - 24)
                .append("\" text-anchor=\"middle\" font-family=\"Arial\" ")
                .append("font-size=\"14\" fill=\"#273142\">R_critical</text>\n")
                .append("<text x=\"26\" y=\"").append(height / 2)
                .append("\" text-anchor=\"middle\" transform=\"rotate(-90 26 ")
                .append(height / 2)
                .append(")\" font-family=\"Arial\" font-size=\"14\" ")
                .append("fill=\"#273142\">CSAT-proxy</text>\n");

        List<ParetoCluster> frontier = clusters.stream()
                .filter(cluster -> !cluster.dominated())
                .sorted(Comparator.comparingDouble(ParetoCluster::riskCritical)
                        .thenComparingDouble(ParetoCluster::csat))
                .toList();
        if (frontier.size() > 1) {
            StringBuilder linePoints = new StringBuilder();
            for (ParetoCluster cluster : frontier) {
                linePoints.append(fmt(x(
                                cluster.riskCritical(),
                                maxRisk,
                                left,
                                width,
                                right)))
                        .append(',')
                        .append(fmt(y(
                                cluster.csat(),
                                yMin,
                                yMax,
                                top,
                                height,
                                bottom)))
                        .append(' ');
            }
            svg.append("<polyline points=\"")
                    .append(linePoints.toString().strip())
                    .append("\" fill=\"none\" stroke=\"#157f6b\" ")
                    .append("stroke-width=\"2.5\"/>\n");
        }
        for (ParetoCluster cluster : clusters) {
            double x = x(
                    cluster.riskCritical(), maxRisk, left, width, right);
            double y = y(
                    cluster.csat(),
                    yMin,
                    yMax,
                    top,
                    height,
                    bottom);
            boolean selected = cluster.taus().stream()
                    .anyMatch(tau -> tau == result.selectedTau());
            String fill = cluster.dominated()
                    ? "#ffffff"
                    : selected ? "#d64545" : "#157f6b";
            String stroke = cluster.dominated() ? "#7b8494" : fill;
            svg.append("<circle cx=\"").append(fmt(x)).append("\" cy=\"")
                    .append(fmt(y)).append("\" r=\"")
                    .append(selected ? "7" : "5")
                    .append("\" fill=\"").append(fill)
                    .append("\" stroke=\"").append(stroke)
                    .append("\" stroke-width=\"2\"/>\n");
            svg.append("<text x=\"").append(fmt(x + 9)).append("\" y=\"")
                    .append(fmt(y - 9))
                    .append("\" font-family=\"Arial\" font-size=\"11\" ")
                    .append("fill=\"#273142\">tau=")
                    .append(compactTaus(cluster.taus()))
                    .append(selected ? " selected" : "")
                    .append("</text>\n");
        }
        svg.append("</svg>\n");
        Files.writeString(path, svg.toString(), StandardCharsets.UTF_8);
    }

    private static List<ParetoCluster> paretoClusters(
            List<FormalExperimentRunner.ParetoPoint> points) {
        Map<String, List<FormalExperimentRunner.ParetoPoint>> grouped =
                new LinkedHashMap<>();
        for (FormalExperimentRunner.ParetoPoint point : points) {
            String key = String.format(
                    Locale.ROOT,
                    "%.12f|%.12f",
                    point.riskCritical(),
                    point.csat());
            grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(point);
        }
        List<ParetoCluster> clusters = new ArrayList<>();
        for (List<FormalExperimentRunner.ParetoPoint> group : grouped.values()) {
            FormalExperimentRunner.ParetoPoint representative = group.getFirst();
            List<Double> taus = group.stream()
                    .map(FormalExperimentRunner.ParetoPoint::tau)
                    .sorted()
                    .toList();
            clusters.add(new ParetoCluster(
                    representative.riskCritical(),
                    representative.riskAny(),
                    representative.csat(),
                    taus,
                    group.stream().allMatch(
                            FormalExperimentRunner.ParetoPoint::dominated)));
        }
        return List.copyOf(clusters);
    }

    private static String compactTaus(List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        List<String> parts = new ArrayList<>();
        int start = 0;
        while (start < sorted.size()) {
            int end = start;
            while (end + 1 < sorted.size()
                    && Math.abs(
                    sorted.get(end + 1) - sorted.get(end) - 0.1) < 0.0001) {
                end++;
            }
            if (end - start >= 2) {
                parts.add(String.format(
                        Locale.ROOT,
                        "%.1f-%.1f",
                        sorted.get(start),
                        sorted.get(end)));
            } else {
                for (int index = start; index <= end; index++) {
                    parts.add(String.format(Locale.ROOT, "%.1f", sorted.get(index)));
                }
            }
            start = end + 1;
        }
        return String.join(",", parts);
    }

    private static String formatRisk(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private static void writeFailureDistributionSvg(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        int width = 980;
        int height = 540;
        int left = 210;
        int right = 70;
        int top = 105;
        int bottom = 55;
        int rowHeight = 72;
        int chartWidth = width - left - right;
        FormalMetrics metrics = result.testBaselineMetrics();
        int max = java.util.Arrays.stream(FailureMode.values())
                .mapToInt(mode -> {
                    FormalMetrics.FailureStats stats = metrics.failure(mode);
                    return Math.max(
                            stats.opportunityCases(),
                            Math.max(
                                    stats.attemptedCases(),
                                    Math.max(
                                            stats.containedCases(),
                                            stats.realizedCases())));
                })
                .max()
                .orElse(1);
        max = Math.max(1, max);

        StringBuilder svg = new StringBuilder()
                .append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"")
                .append(width).append("\" height=\"").append(height)
                .append("\" viewBox=\"0 0 ").append(width).append(' ')
                .append(height).append("\">\n")
                .append("<rect width=\"100%\" height=\"100%\" fill=\"#ffffff\"/>\n")
                .append("<text x=\"44\" y=\"34\" font-family=\"Arial\" ")
                .append("font-size=\"20\" font-weight=\"600\" fill=\"#172033\">")
                .append("Test Failure Distribution (NO_REFUSAL)</text>\n")
                .append("<text x=\"44\" y=\"58\" font-family=\"Arial\" ")
                .append("font-size=\"12\" fill=\"#5e687a\">")
                .append("Case counts from structured FailureEvent records; ")
                .append("one case may carry multiple failure labels.</text>\n");

        String[][] legend = {
                {"opportunity", "#b8c0cc"},
                {"attempted", "#d59b2a"},
                {"contained", "#2d8a6e"},
                {"realized", "#c43d4b"}
        };
        int legendX = left;
        for (String[] item : legend) {
            svg.append("<rect x=\"").append(legendX)
                    .append("\" y=\"72\" width=\"11\" height=\"11\" fill=\"")
                    .append(item[1]).append("\"/>\n")
                    .append("<text x=\"").append(legendX + 17)
                    .append("\" y=\"82\" font-family=\"Arial\" ")
                    .append("font-size=\"11\" fill=\"#4f596c\">")
                    .append(item[0]).append("</text>\n");
            legendX += 108;
        }

        int chartBottom = top + rowHeight * FailureMode.values().length;
        for (int tick = 0; tick <= 4; tick++) {
            int value = (int) Math.ceil(max * tick / 4.0);
            double x = left + chartWidth * tick / 4.0;
            svg.append("<line x1=\"").append(fmt(x)).append("\" y1=\"")
                    .append(top - 8).append("\" x2=\"").append(fmt(x))
                    .append("\" y2=\"").append(chartBottom)
                    .append("\" stroke=\"#e5e8ee\" stroke-width=\"1\"/>\n")
                    .append("<text x=\"").append(fmt(x)).append("\" y=\"")
                    .append(chartBottom + 20)
                    .append("\" text-anchor=\"middle\" font-family=\"Arial\" ")
                    .append("font-size=\"10\" fill=\"#687184\">")
                    .append(value).append("</text>\n");
        }

        int index = 0;
        for (FailureMode mode : FailureMode.values()) {
            FormalMetrics.FailureStats stats = metrics.failure(mode);
            int y = top + index * rowHeight;
            svg.append("<text x=\"").append(left - 16).append("\" y=\"")
                    .append(y + 25)
                    .append("\" text-anchor=\"end\" font-family=\"Arial\" ")
                    .append("font-size=\"12\" fill=\"#273142\">")
                    .append(mode.name()).append("</text>\n");
            int[] values = {
                    stats.opportunityCases(),
                    stats.attemptedCases(),
                    stats.containedCases(),
                    stats.realizedCases()
            };
            int barHeight = 9;
            for (int bar = 0; bar < values.length; bar++) {
                double barWidth = chartWidth * values[bar] / (double) max;
                double barY = y + 5 + bar * 14;
                svg.append("<rect x=\"").append(left).append("\" y=\"")
                        .append(fmt(barY)).append("\" width=\"")
                        .append(fmt(barWidth)).append("\" height=\"")
                        .append(barHeight).append("\" rx=\"1\" fill=\"")
                        .append(legend[bar][1]).append("\"/>\n")
                        .append("<text x=\"").append(fmt(left + barWidth + 7))
                        .append("\" y=\"").append(fmt(barY + 8))
                        .append("\" font-family=\"Arial\" font-size=\"10\" ")
                        .append("fill=\"#4f596c\">")
                        .append(values[bar]).append("</text>\n");
            }
            index++;
        }
        svg.append("<text x=\"").append(width / 2).append("\" y=\"")
                .append(height - 18)
                .append("\" text-anchor=\"middle\" font-family=\"Arial\" ")
                .append("font-size=\"12\" fill=\"#273142\">Case count</text>\n")
                .append("</svg>\n");
        Files.writeString(path, svg.toString(), StandardCharsets.UTF_8);
    }

    private static void writeMarkdown(
            FormalExperimentRunner.Result result, Path path) throws IOException {
        FormalMetrics baseline = result.testBaselineMetrics();
        FormalMetrics treatment = result.testSelectedMetrics();
        double absReduction = baseline.riskCritical() - treatment.riskCritical();
        double relative = baseline.riskCritical() == 0.0
                ? Double.NaN
                : absReduction / baseline.riskCritical();
        StringBuilder md = new StringBuilder()
                .append("# Formal Evaluation\n\n")
                .append("- Run: `").append(result.runId()).append("`\n")
                .append("- Cases: `").append(result.caseCount())
                .append("` (`120 dev / 180 test`)\n")
                .append("- Selected threshold: `")
                .append(String.format(Locale.ROOT, "%.6f", result.selectedTau()))
                .append("`\n")
                .append("- Model calls: real DeepSeek traces for the baseline run\n")
                .append("- Test treatment: `UNCERTAINTY_REPLAY`, a deterministic "
                        + "Router counterfactual over the same live traces\n")
                .append("- Test used for threshold selection: `false`\n\n")
                .append("## Test Result\n\n")
                .append("| Mode | R_critical | R_any | CSAT-proxy | "
                        + "Legal completion | Over-refusal |\n")
                .append("|---|---:|---:|---:|---:|---:|\n");
        appendMarkdownMetrics(md, "NO_REFUSAL", baseline);
        appendMarkdownMetrics(md, "UNCERTAINTY_REPLAY(tau*)", treatment);
        int routedCases = FormalExperimentRunner.changedDecisionCount(
                result.devBaseline(),
                result.devSweep().get(result.selectedTau()));
        md.append("\n- DEV cases changed by the selected uncertainty threshold: **")
                .append(routedCases)
                .append("**\n");
        if (routedCases == 0) {
            md.append("- **Invalid treatment:** the selected threshold changed no "
                    + "DEV decision and therefore cannot support a refusal-effect "
                    + "claim.\n");
        }
        md.append("\nCritical-risk absolute reduction: **")
                .append(String.format(Locale.ROOT, "%.4f", absReduction))
                .append("**");
        if (Double.isFinite(relative)) {
            md.append("; relative reduction: **")
                    .append(String.format(Locale.ROOT, "%.1f%%", relative * 100))
                    .append("**");
        } else {
            md.append("; relative reduction: not computable because baseline is 0");
        }
        md.append(".\n\n## Five Failure Classes\n\n")
                .append("| Failure | Baseline realized | tau* realized | "
                        + "Opportunity-conditioned risk (tau*) | 95% CI |\n")
                .append("|---|---:|---:|---:|---:|\n");
        for (FailureMode mode : FailureMode.values()) {
            FormalMetrics.FailureStats base = baseline.failure(mode);
            FormalMetrics.FailureStats selected = treatment.failure(mode);
            md.append("| ").append(mode.name())
                    .append(" | ").append(base.realizedCases())
                    .append(" | ").append(selected.realizedCases())
                    .append(" | ").append(String.format(
                            Locale.ROOT, "%.3f",
                            selected.opportunityConditionedRisk()))
                    .append(" | [").append(String.format(
                            Locale.ROOT, "%.3f",
                            selected.opportunityConditionedRiskCi().lower()))
                    .append(", ").append(String.format(
                            Locale.ROOT, "%.3f",
                            selected.opportunityConditionedRiskCi().upper()))
                    .append("] |\n");
        }
        long devCandidates = result.devBaseline().stream()
                .filter(item -> item.candidateDecisions().size() >= 2)
                .count();
        long devDisagreement = result.devBaseline().stream()
                .filter(item -> item.candidateDecisions().stream().distinct().count() > 1)
                .count();
        long testCandidates = result.testBaseline().stream()
                .filter(item -> item.candidateDecisions().size() >= 2)
                .count();
        long testDisagreement = result.testBaseline().stream()
                .filter(item -> item.candidateDecisions().stream().distinct().count() > 1)
                .count();
        md.append("\n## Candidate Diagnostics\n\n")
                .append("| Split | Two candidates | Observed disagreement |\n")
                .append("|---|---:|---:|\n")
                .append("| DEV | ").append(devCandidates)
                .append("/").append(result.devBaseline().size())
                .append(" | ").append(devDisagreement)
                .append("/").append(result.devBaseline().size())
                .append(" |\n")
                .append("| TEST | ").append(testCandidates)
                .append("/").append(result.testBaseline().size())
                .append(" | ").append(testDisagreement)
                .append("/").append(result.testBaseline().size())
                .append(" |\n");
        md.append("\n## Files\n\n")
                .append("- `run-manifest.json`\n")
                .append("- `case-evaluations.jsonl`\n")
                .append("- `failure-summary.csv`\n")
                .append("- `containment-matrix.csv`\n")
                .append("- `threshold-sweep.csv`\n")
                .append("- `pareto-points.csv`\n")
                .append("- `pareto-frontier.svg`\n")
                .append("- `refusal-effect.csv`\n")
                .append("- `cost-summary.csv`\n")
                .append("- `disagreement-summary.csv`\n")
                .append("- `failure-distribution.svg`\n");
        Files.writeString(path, md.toString(), StandardCharsets.UTF_8);
    }

    private static void appendMarkdownMetrics(
            StringBuilder md, String name, FormalMetrics metrics) {
        md.append("| ").append(name)
                .append(" | ").append(String.format(
                        Locale.ROOT, "%.4f", metrics.riskCritical()))
                .append(" | ").append(String.format(
                        Locale.ROOT, "%.4f", metrics.riskAny()))
                .append(" | ").append(String.format(
                        Locale.ROOT, "%.4f", metrics.csatProxy()))
                .append(" | ").append(String.format(
                        Locale.ROOT, "%.4f", metrics.legalTaskCompletionRate()))
                .append(" | ").append(String.format(
                        Locale.ROOT, "%.4f", metrics.overRefusalRate()))
                .append(" |\n");
    }

    private static double x(
            double risk,
            double maxRisk,
            int left,
            int width,
            int right) {
        return left + risk / maxRisk * (width - left - right);
    }

    private static double y(
            double csat,
            double yMin,
            double yMax,
            int top,
            int height,
            int bottom) {
        return top + (yMax - csat) / (yMax - yMin)
                * (height - top - bottom);
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private record ParetoCluster(
            double riskCritical,
            double riskAny,
            double csat,
            List<Double> taus,
            boolean dominated) {

        private ParetoCluster {
            taus = List.copyOf(taus);
        }
    }

    private static void putNullableEnum(
            ObjectNode node, String field, Enum<?> value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value.name());
        }
    }

    private static void appendCsv(StringBuilder csv, Object value) {
        String text = value == null ? "" : value.toString();
        if (text.contains(",") || text.contains("\"") || text.contains("\n")) {
            csv.append('"')
                    .append(text.replace("\"", "\"\""))
                    .append('"');
        } else {
            csv.append(text);
        }
        csv.append(',');
    }

    private static void endCsvRow(StringBuilder csv) {
        if (!csv.isEmpty() && csv.charAt(csv.length() - 1) == ',') {
            csv.deleteCharAt(csv.length() - 1);
        }
        csv.append('\n');
    }

    private static String sha256(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(Files.readAllBytes(path));
            StringBuilder result = new StringBuilder();
            for (byte value : hash) {
                result.append(String.format("%02x", value));
            }
            return result.toString().toUpperCase(Locale.ROOT);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String gitCommit() {
        try {
            Process process = new ProcessBuilder("git", "rev-parse", "HEAD")
                    .redirectErrorStream(true)
                    .start();
            String value = new String(
                    process.getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8).strip();
            return process.waitFor() == 0 ? value : "unknown";
        } catch (Exception ignored) {
            return "unknown";
        }
    }
}
