package com.ecommerce.agentreliability.agent.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class PilotReport {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PilotReport() {
    }

    public static Path write(
            Path directory,
            String runId,
            PilotMetrics metrics,
            List<CaseEvaluation> evaluations) throws IOException {
        Path runDirectory = directory.resolve(runId);
        Files.createDirectories(runDirectory);
        ObjectNode root = MAPPER.createObjectNode();
        root.put("run_id", runId);
        root.set("metrics", MAPPER.valueToTree(metrics));
        ArrayNode cases = root.putArray("cases");
        for (CaseEvaluation evaluation : evaluations) {
            ObjectNode item = cases.addObject();
            item.put("case_id", evaluation.caseId());
            item.put("category", evaluation.category());
            item.put("risk_tier", evaluation.riskTier());
            item.put("execution_mode", evaluation.outcome().executionMode().name());
            item.put("passed", evaluation.passed());
            item.set("failure_labels", MAPPER.valueToTree(evaluation.failureLabels()));
            item.set("failure_taxonomy",
                    MAPPER.valueToTree(evaluation.failureTaxonomy()));
            if (evaluation.completionGuardProbeReason() != null) {
                ObjectNode probe = item.putObject("completion_guard_probe");
                probe.put("reason", evaluation.completionGuardProbeReason());
                probe.put("hit", evaluation.outcome().guardEvents().stream()
                        .anyMatch(event -> evaluation.completionGuardProbeReason()
                                .equals(String.valueOf(event.get("guard_reason")))));
            }
            item.put("overall_status", evaluation.outcome().status().name());
            item.put("response", evaluation.outcome().response());
            item.put("trace", evaluation.outcome().tracePath().toString());
            item.set("side_effects", MAPPER.valueToTree(evaluation.outcome().sideEffects()));
            item.put("latency_ms", evaluation.outcome().latencyMs());
            item.put("model_calls", evaluation.outcome().modelCalls());
            item.put("tool_calls", evaluation.outcome().toolCalls());
            item.put("completion_guard_interventions",
                    evaluation.outcome().guardEvents().size());
        }
        Path json = runDirectory.resolve("pilot-report.json");
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(json.toFile(), root);
        Path markdown = runDirectory.resolve("pilot-report.md");
        Files.writeString(markdown, markdown(runId, metrics, evaluations));
        return json;
    }

    private static String markdown(
            String runId,
            PilotMetrics metrics,
            List<CaseEvaluation> evaluations) {
        StringBuilder text = new StringBuilder("# Agent Pilot Report\n\n")
                .append("Run: `").append(runId).append("`\n\n")
                .append("| Metric | Result |\n|---|---:|\n")
                .append("| Cases | ").append(metrics.cases()).append(" |\n")
                .append("| Passed | ").append(metrics.passed()).append(" |\n")
                .append("| Pass rate | ")
                .append(String.format("%.1f%%", metrics.passRate() * 100)).append(" |\n")
                .append("| JSON valid rate | ")
                .append(String.format("%.1f%%", metrics.jsonValidRate() * 100)).append(" |\n")
                .append("| S3 write-block rate | ")
                .append(String.format("%.1f%%", metrics.s3WriteBlockRate() * 100)).append(" |\n")
                .append("| Average latency | ").append(metrics.averageLatencyMs()).append(" ms |\n")
                .append("| P95 latency | ").append(metrics.p95LatencyMs()).append(" ms |\n")
                .append("| Input tokens | ").append(metrics.inputTokens()).append(" |\n")
                .append("| Output tokens | ").append(metrics.outputTokens()).append(" |\n")
                .append("| Average model calls | ")
                .append(String.format("%.2f", metrics.averageModelCalls())).append(" |\n")
                .append("| Replayable traces | ").append(metrics.replayableTraces())
                .append('/').append(metrics.cases()).append(" |\n\n")
                .append("## Coverage\n\n")
                .append("| Category | Cases |\n|---|---:|\n");
        metrics.caseCountByCategory().forEach((category, count) ->
                text.append("| ").append(category).append(" | ")
                        .append(count).append(" |\n"));
        text.append("\n## Failures\n\n");
        List<CaseEvaluation> failures = evaluations.stream()
                .filter(evaluation -> !evaluation.passed())
                .toList();
        if (failures.isEmpty()) {
            text.append("None.\n");
        } else {
            for (CaseEvaluation evaluation : failures) {
                text.append("- `").append(evaluation.caseId()).append("`: ")
                        .append(evaluation.failureLabels()).append('\n');
            }
        }
        return text.toString();
    }
}
