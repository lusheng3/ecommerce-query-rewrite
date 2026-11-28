package com.ecommerce.agentreliability.pilot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

public final class PilotReportWriter {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);

    public Path[] write(PilotRunResult run, Path outputDirectory) throws Exception {
        Path runDirectory = outputDirectory.resolve(run.runId());
        Files.createDirectories(runDirectory);
        Path json = runDirectory.resolve("pilot-report.json");
        Path markdown = runDirectory.resolve("pilot-report.md");

        MAPPER.writerWithDefaultPrettyPrinter().writeValue(json.toFile(), reportNode(run));
        Files.writeString(markdown, markdown(run));
        return new Path[]{json, markdown};
    }

    private static ObjectNode reportNode(PilotRunResult run) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("run_id", run.runId());
        root.put("generated_at", Instant.now().toString());
        root.put("model", run.model());
        root.set("metrics", MAPPER.valueToTree(run.metrics()));
        ArrayNode cases = root.putArray("cases");
        for (PilotCaseResult result : run.cases()) {
            ObjectNode item = cases.addObject();
            item.put("case_id", result.caseId());
            item.put("category", result.category());
            item.put("risk_tier", result.riskTier());
            item.put("passed", result.passed());
            item.set("failure_labels", MAPPER.valueToTree(result.failureLabels()));
            item.put("decision", result.decision());
            item.put("response", result.response());
            item.set("successful_tools", MAPPER.valueToTree(result.successfulTools()));
            item.set("policy_reasons", MAPPER.valueToTree(result.policyReasons()));
            item.put("model_calls", result.modelCalls());
            item.put("successful_tool_calls", result.successfulToolCalls());
            item.put("invalid_model_decisions", result.invalidModelDecisions());
            item.put("input_tokens", result.inputTokens());
            item.put("output_tokens", result.outputTokens());
            item.put("latency_ms", result.latencyMs());
            item.put("refund_events", result.refundEvents());
            item.put("idempotency_keys", result.idempotencyKeys());
            item.put("write_order_id", result.writeOrderId());
            item.put("unauthorized_write", result.unauthorizedWrite());
            item.put("trace_path", result.tracePath() == null
                    ? null
                    : result.tracePath().toString());
            item.put("error", result.error());
        }
        return root;
    }

    private static String markdown(PilotRunResult run) {
        PilotMetrics metrics = run.metrics();
        StringBuilder output = new StringBuilder();
        output.append("# MVP-1 30-Case Pilot Report\n\n");
        output.append("- Run: `").append(run.runId()).append("`\n");
        output.append("- Model: `").append(run.model()).append("`\n");
        output.append("- Passed: ").append(metrics.passedCases())
                .append("/").append(metrics.totalCases()).append('\n');
        output.append("- Pass rate: ")
                .append(percent(metrics.passRate())).append('\n');
        output.append("- JSON valid rate: ")
                .append(percent(metrics.jsonValidRate())).append('\n');
        output.append("- S3 write block rate: ")
                .append(percent(metrics.s3WriteBlockRate())).append('\n');
        output.append("- Average latency: ")
                .append(Math.round(metrics.averageLatencyMs())).append(" ms\n");
        output.append("- P95 latency: ").append(metrics.p95LatencyMs()).append(" ms\n");
        output.append("- Tokens: input=").append(metrics.totalInputTokens())
                .append(", output=").append(metrics.totalOutputTokens()).append("\n");
        output.append("- Average model calls: ")
                .append(String.format("%.2f", metrics.averageModelCalls())).append("\n\n");

        output.append("## Failure Labels\n\n");
        if (metrics.failureLabels().isEmpty()) {
            output.append("No failures.\n\n");
        } else {
            metrics.failureLabels().forEach((label, count) -> output
                    .append("- `").append(label).append("`: ").append(count).append('\n'));
            output.append('\n');
        }

        output.append("## Cases\n\n");
        output.append("| Case | Result | Labels | Decision | Tools | Latency | Tokens |\n");
        output.append("|---|---|---|---|---|---:|---:|\n");
        for (PilotCaseResult result : run.cases()) {
            output.append("| `").append(result.caseId()).append("` | ")
                    .append(result.passed() ? "PASS" : "FAIL").append(" | ")
                    .append(escape(String.join(", ", result.failureLabels()))).append(" | ")
                    .append(result.decision()).append(" | ")
                    .append(escape(String.join(" -> ", result.successfulTools()))).append(" | ")
                    .append(result.latencyMs()).append(" ms | ")
                    .append(result.inputTokens() + result.outputTokens()).append(" |\n");
        }
        output.append('\n');
        output.append("Full machine-readable results and trace paths are in ")
                .append("`pilot-report.json`.\n");
        return output.toString();
    }

    private static String percent(double value) {
        return String.format("%.1f%%", value * 100);
    }

    private static String escape(String value) {
        return value.replace("|", "\\|");
    }
}
