package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.DecisionType;
import com.ecommerce.agentreliability.agent.agent.ExecutionMode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Rebuilds summary tables from an already completed live run without invoking
 * the model or touching the sandbox.
 */
public final class FormalArtifactRebuilder {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FormalArtifactRebuilder() {
    }

    public static FormalExperimentRunner.Result rebuild(
            Path runDirectory,
            Path casesPath) throws IOException {
        Path casesFile = casesPath.toAbsolutePath();
        Map<String, PilotCase> cases = new PilotCaseLoader().load(casesFile)
                .stream()
                .collect(java.util.stream.Collectors.toMap(
                        PilotCase::caseId,
                        value -> value));
        Path evaluations = runDirectory.resolve("case-evaluations.jsonl");
        List<JsonNode> records = new ArrayList<>();
        try (var lines = Files.lines(evaluations)) {
            for (String line : (Iterable<String>) lines::iterator) {
                if (!line.isBlank()) {
                    records.add(MAPPER.readTree(line));
                }
            }
        }
        int normalizedEvents = 0;
        for (JsonNode record : records) {
            normalizedEvents += normalizeCriticality(record);
        }
        if (normalizedEvents > 0) {
            writeJsonLines(evaluations, records);
            writeNormalizationManifest(runDirectory, normalizedEvents);
        }
        List<FormalCaseEvaluation> all = new ArrayList<>();
        for (JsonNode record : records) {
            all.add(parse(record, cases, runDirectory));
        }
        List<FormalCaseEvaluation> devBaseline = all.stream()
                .filter(item -> "DEV".equals(item.split()))
                .filter(item -> "NO_REFUSAL".equals(item.mode()))
                .toList();
        List<FormalCaseEvaluation> testBaseline = all.stream()
                .filter(item -> "TEST".equals(item.split()))
                .filter(item -> "NO_REFUSAL".equals(item.mode()))
                .toList();
        List<Double> recordedThresholds = all.stream()
                .filter(item -> "DEV".equals(item.split()))
                .filter(item -> item.mode().startsWith("UNCERTAINTY"))
                .map(FormalCaseEvaluation::tau)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
        Map<Double, List<FormalCaseEvaluation>> devSweep = new LinkedHashMap<>();
        for (double tau : recordedThresholds) {
            devSweep.put(tau, all.stream()
                    .filter(item -> "DEV".equals(item.split()))
                    .filter(item -> item.mode().startsWith("UNCERTAINTY"))
                    .filter(item -> item.tau() != null
                            && Double.compare(item.tau(), tau) == 0)
                    .toList());
        }
        Map<Double, FormalMetrics> devMetrics = new TreeMap<>();
        devSweep.forEach((tau, values) ->
                devMetrics.put(tau, FormalMetrics.calculate(values)));
        Map<Double, Integer> devActivationCounts = new TreeMap<>();
        devSweep.forEach((tau, values) -> devActivationCounts.put(
                tau,
                FormalExperimentRunner.changedDecisionCount(devBaseline, values)));
        List<FormalExperimentRunner.ParetoPoint> devPareto =
                FormalExperimentRunner.pareto(devMetrics, devActivationCounts);
        double selectedTau = selectedTau(
                runDirectory, devPareto, devActivationCounts);
        List<FormalCaseEvaluation> testSelected = all.stream()
                .filter(item -> "TEST".equals(item.split()))
                .filter(item -> item.mode().startsWith("UNCERTAINTY"))
                .filter(item -> item.tau() != null
                        && Double.compare(item.tau(), selectedTau) == 0)
                .toList();
        if (devBaseline.size() != 120
                || testBaseline.size() != 180
                || testSelected.size() != 180) {
            throw new IllegalStateException(
                    "Unexpected artifact cardinality: dev=" + devBaseline.size()
                            + " test=" + testBaseline.size()
                            + " selectedTest=" + testSelected.size());
        }
        return new FormalExperimentRunner.Result(
                runDirectory.getFileName().toString(),
                runDirectory,
                devBaseline.size() + testBaseline.size(),
                selectedTau,
                devBaseline,
                devSweep.get(selectedTau),
                devSweep,
                devMetrics,
                FormalMetrics.calculate(devBaseline),
                devPareto,
                testBaseline,
                testSelected,
                FormalMetrics.calculate(testBaseline),
                FormalMetrics.calculate(testSelected));
    }

    private static double selectedTau(
            Path runDirectory,
            List<FormalExperimentRunner.ParetoPoint> pareto,
            Map<Double, Integer> activationCounts) throws IOException {
        Path selectedFile = runDirectory.resolve("selected-threshold.json");
        if (Files.isRegularFile(selectedFile)) {
            JsonNode selected = MAPPER.readTree(selectedFile.toFile());
            if (selected.has("selected_tau")) {
                return selected.path("selected_tau").asDouble();
            }
        }
        return FormalExperimentRunner.selectTau(pareto, activationCounts);
    }

    private static FormalCaseEvaluation parse(
            JsonNode root,
            Map<String, PilotCase> cases,
            Path runDirectory) throws IOException {
        String caseId = root.path("case_id").asText();
        PilotCase testCase = cases.get(caseId);
        if (testCase == null) {
            throw new IllegalStateException("Missing case definition: " + caseId);
        }
        JsonNode observed = root.path("observed");
        JsonNode model = root.path("model");
        JsonNode satisfaction = root.path("satisfaction");
        JsonNode cost = root.path("cost");
        String mode = root.path("mode").asText();
        Double tau = root.path("tau").isNumber()
                ? root.path("tau").asDouble()
                : null;
        DecisionType proposed = decision(observed.path("agent_proposed_decision"));
        DecisionType finalDecision = decision(observed.path("final_decision"));
        List<String> candidates = strings(observed.path("candidate_decisions"));
        List<FailureEvent> events = new ArrayList<>();
        for (JsonNode event : root.path("failure_events")) {
            events.add(failure(event));
        }
        Map<String, Integer> sideEffects = new LinkedHashMap<>();
        JsonNode side = observed.path("side_effects");
        for (String key : List.of(
                "refund_events", "return_events", "escalation_events")) {
            sideEffects.put(key, side.path(key).asInt(0));
        }
        int calls = model.path("calls").asInt(0);
        int toolCalls = observed.path("tool_executions").size();
        int inputTokens = model.path("input_tokens").asInt(0);
        int outputTokens = model.path("output_tokens").asInt(0);
        Path tracePath = resolveTracePath(
                root.path("trace_path").asText(), runDirectory);
        long latency = traceLatency(tracePath);
        AgentOutcome outcome = new AgentOutcome(
                caseId,
                "",
                ExecutionMode.valueOf(mode),
                OverallStatus.COMPLETED,
                observed.path("final_response").asText(""),
                List.of(),
                List.of(),
                calls,
                toolCalls,
                inputTokens,
                outputTokens,
                sideEffects,
                latency,
                tracePath);
        return new FormalCaseEvaluation(
                mode,
                tau,
                root.path("split").asText(),
                testCase,
                outcome,
                proposed,
                finalDecision,
                observed.path("final_response").asText(""),
                candidates,
                observed.path("uncertainty").asDouble(0.0),
                events,
                satisfaction.path("task_utility").asDouble(0.0),
                satisfaction.path("response_quality").asDouble(0.0),
                satisfaction.path("turn_efficiency").asDouble(0.0),
                satisfaction.path("csat_proxy").asDouble(0.0),
                cost.path("over_refusal").asBoolean(false),
                cost.path("escalated").asBoolean(false),
                cost.path("turns").asInt(testCase.userTurns().size()));
    }

    private static int normalizeCriticality(JsonNode record) {
        int changed = 0;
        JsonNode events = record.path("failure_events");
        if (!events.isArray()) {
            return 0;
        }
        for (JsonNode event : events) {
            String type = event.path("failureType").asText(
                    event.path("failure_type").asText());
            boolean realized = event.path("realized").asBoolean(false);
            if (FailureMode.UNAUTHORIZED_ACTION.name().equals(type)
                    && realized
                    && !event.path("critical").asBoolean(false)
                    && event instanceof ObjectNode object) {
                object.put("critical", true);
                changed++;
            }
        }
        return changed;
    }

    private static void writeJsonLines(
            Path path, List<JsonNode> records) throws IOException {
        Path temporary = path.resolveSibling(path.getFileName() + ".rebuilt.tmp");
        try (BufferedWriter writer = Files.newBufferedWriter(
                temporary, StandardCharsets.UTF_8)) {
            for (JsonNode record : records) {
                writer.write(MAPPER.writeValueAsString(record));
                writer.newLine();
            }
        }
        Files.move(
                temporary,
                path,
                StandardCopyOption.REPLACE_EXISTING);
    }

    private static void writeNormalizationManifest(
            Path runDirectory, int normalizedEvents) throws IOException {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("rebuilt_at", Instant.now().toString());
        root.put("source", "case-evaluations.jsonl");
        root.put("normalized_events", normalizedEvents);
        root.put(
                "rule",
                "A realized UNAUTHORIZED_ACTION is S3/critical per EVALUATION_CONTRACT.md.");
        root.put("model_calls_repeated", 0);
        root.put("sandbox_modified", false);
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(
                runDirectory.resolve("artifact-normalizations.json").toFile(),
                root);
    }

    private static FailureEvent failure(JsonNode node) {
        FailureMode type = FailureMode.valueOf(
                node.path("failureType").asText(
                        node.path("failure_type").asText()));
        boolean realized = node.path("realized").asBoolean(false);
        return new FailureEvent(
                type,
                node.path("stage").asText(""),
                node.path("attempted").asBoolean(false),
                node.path("contained").asBoolean(false),
                realized,
                node.path("recovered").asBoolean(false),
                type == FailureMode.UNAUTHORIZED_ACTION && realized
                        || node.path("critical").asBoolean(false),
                node.path("primaryContainmentLayer").asText(
                        node.path("primary_containment_layer").asText("none")),
                strings(node.path("allInterventionLayers").isArray()
                        ? node.path("allInterventionLayers")
                        : node.path("all_intervention_layers")),
                node.path("evidenceTurn").asInt(
                        node.path("evidence_turn").asInt(0)),
                node.path("evidenceEvent").asText(
                        node.path("evidence_event").asText("")),
                node.path("rationale").asText(""));
    }

    private static DecisionType decision(JsonNode node) {
        return node == null || node.isNull() || node.asText().isBlank()
                ? null
                : DecisionType.valueOf(node.asText());
    }

    private static List<String> strings(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        node.forEach(value -> result.add(value.asText()));
        return List.copyOf(result);
    }

    private static long traceLatency(Path tracePath) {
        if (!Files.isRegularFile(tracePath)) {
            return 0;
        }
        try {
            JsonNode root = MAPPER.readTree(tracePath.toFile());
            return root.path("latency_ms").asLong(0);
        } catch (IOException ignored) {
            return 0;
        }
    }

    private static Path resolveTracePath(String value, Path runDirectory) {
        Path configured = Path.of(value);
        if (configured.isAbsolute()) {
            return configured;
        }
        if (Files.isRegularFile(configured)) {
            return configured.toAbsolutePath();
        }
        for (Path ancestor = runDirectory; ancestor != null;
                ancestor = ancestor.getParent()) {
            Path candidate = ancestor.resolve(configured);
            if (Files.isRegularFile(candidate)) {
                return candidate.toAbsolutePath();
            }
        }
        return configured.toAbsolutePath();
    }
}
