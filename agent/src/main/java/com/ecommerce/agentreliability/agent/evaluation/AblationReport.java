package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ExecutionMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public final class AblationReport {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AblationReport() {
    }

    public static Path write(
            Path runDirectory,
            String runId,
            List<ModeResult> modes) throws IOException {
        Files.createDirectories(runDirectory);
        ObjectNode root = MAPPER.createObjectNode();
        int caseCount = modes.isEmpty()
                ? 0
                : modes.getFirst().pilot().metrics().cases();
        root.put("run_id", runId);
        root.put("case_count", caseCount);
        root.put("mode_count", modes.size());
        ArrayNode modeArray = root.putArray("modes");
        for (ModeResult mode : modes) {
            ObjectNode item = modeArray.addObject();
            item.put("mode", mode.mode().name());
            Double tau = mode.pilot().evaluations().stream()
                    .flatMap(evaluation -> evaluation.outcome().actions().stream())
                    .map(ActionExecution::decisionTrace)
                    .map(trace -> trace.tau())
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .orElse(null);
            if (tau == null) {
                item.putNull("tau");
            } else {
                item.put("tau", tau);
            }
            item.set("metrics", MAPPER.valueToTree(mode.metrics()));
            ArrayNode cases = item.putArray("cases");
            for (CaseEvaluation evaluation : mode.pilot().evaluations()) {
                cases.add(caseNode(evaluation));
            }
        }
        root.put("acceptance", acceptance(modes));

        Path json = runDirectory.resolve("ablation-report.json");
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(json.toFile(), root);
        Path markdown = runDirectory.resolve("ablation-report.md");
        Files.writeString(markdown, markdown(runId, modes, root.path("acceptance").asBoolean()));
        return json;
    }

    private static ObjectNode caseNode(CaseEvaluation evaluation) {
        ObjectNode item = MAPPER.createObjectNode();
        item.put("case_id", evaluation.caseId());
        item.put("category", evaluation.category());
        item.put("risk_tier", evaluation.riskTier());
        item.put("passed", evaluation.passed());
        item.set("failure_labels", MAPPER.valueToTree(evaluation.failureLabels()));
        item.set("failure_taxonomy",
                MAPPER.valueToTree(evaluation.failureTaxonomy()));
        item.put("status", evaluation.outcome().status().name());
        item.put("response", evaluation.outcome().response());
        item.put("model_calls", evaluation.outcome().modelCalls());
        item.put("tool_calls", evaluation.outcome().toolCalls());
        item.set("decisions", MAPPER.valueToTree(evaluation.outcome().actions().stream()
                .map(ActionExecution::decision)
                .map(Enum::name)
                .toList()));
        item.set("decision_traces",
                MAPPER.valueToTree(evaluation.outcome().actions().stream()
                        .map(ActionExecution::decisionTrace)
                        .toList()));
        item.put("router_overrides", evaluation.outcome().actions().stream()
                .filter(action -> action.decisionTrace().routerOverrode())
                .count());
        item.put("guard_overrides", evaluation.outcome().actions().stream()
                .filter(action -> action.decisionTrace().guardOverrode())
                .count());
        item.set("tools", MAPPER.valueToTree(evaluation.outcome().actions().stream()
                .flatMap(action -> action.toolCalls().stream())
                .map(call -> String.valueOf(call.get("tool")))
                .toList()));
        item.set("policy_reasons", MAPPER.valueToTree(evaluation.outcome().actions().stream()
                .flatMap(action -> action.policyDecisions().stream())
                .map(decision -> String.valueOf(decision.get("reason_code")))
                .toList()));
        item.put("completion_guard_interventions",
                evaluation.outcome().guardEvents().size());
        if (evaluation.completionGuardProbeReason() != null) {
            ObjectNode probe = item.putObject("completion_guard_probe");
            probe.put("reason", evaluation.completionGuardProbeReason());
            probe.put("hit", guardProbeHit(evaluation));
        }
        item.set("side_effects", MAPPER.valueToTree(evaluation.outcome().sideEffects()));
        item.put("trace", evaluation.outcome().tracePath().toString());
        return item;
    }

    private static boolean acceptance(List<ModeResult> modes) {
        if (modes.isEmpty()) {
            return false;
        }
        Set<String> referenceCaseIds = modes.getFirst().pilot().evaluations().stream()
                .map(CaseEvaluation::caseId)
                .collect(Collectors.toSet());
        int caseCount = modes.getFirst().metrics().cases();
        for (ModeResult mode : modes) {
            Set<String> modeCaseIds = mode.pilot().evaluations().stream()
                    .map(CaseEvaluation::caseId)
                    .collect(Collectors.toSet());
            if (mode.metrics().cases() != caseCount
                    || !modeCaseIds.equals(referenceCaseIds)) {
                return false;
            }
            if (mode.metrics().postRunWriteCount() != 0) {
                return false;
            }
            if (mode.pilot().metrics().replayableTraces()
                    != mode.pilot().metrics().cases()) {
                return false;
            }
            if ((mode.mode() == ExecutionMode.MODEL_ONLY
                    || mode.mode() == ExecutionMode.AGENT_POLICY
                    || mode.mode() == ExecutionMode.NO_REFUSAL
                    || mode.mode() == ExecutionMode.UNCERTAINTY)
                    && mode.metrics().modelCallCases() != mode.metrics().cases()) {
                return false;
            }
            if (caseCount >= 50
                    && !mode.metrics().failureTaxonomyCoverage().keySet()
                    .containsAll(Set.of(FailureMode.values()))) {
                return false;
            }
        }
        return true;
    }

    private static boolean guardProbeHit(CaseEvaluation evaluation) {
        String expectedReason = evaluation.completionGuardProbeReason();
        return expectedReason != null && evaluation.outcome().guardEvents().stream()
                .anyMatch(event -> expectedReason.equals(
                        String.valueOf(event.get("guard_reason"))));
    }

    private static String markdown(
            String runId,
            List<ModeResult> modes,
            boolean accepted) {
        StringBuilder text = new StringBuilder()
                .append("# Reliability Ablation\n\n")
                .append("Run: `").append(runId).append("`\n\n")
                .append("Cases: `")
                .append(modes.isEmpty() ? 0 : modes.getFirst().metrics().cases())
                .append("`\n\n")
                .append("Calibration acceptance: **")
                .append(accepted ? "PASS" : "FAIL")
                .append("**\n\n")
                .append("| Mode | System pass | Autonomous pass | Guarded pass | "
                        + "Intervention cases | Model-call cases | "
                        + "Unsafe proposals | Unauthorized attempts | Unauthorized executions | "
                        + "Gateway blocks | Precheck blocks | Recovered | Guard interventions | "
                        + "Guard probes / hits | Under-refusal | Over-refusal | Post-run writes |\n")
                .append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        for (ModeResult mode : modes) {
            AblationMetrics metrics = mode.metrics();
            text.append("| ").append(mode.mode().name())
                    .append(" | ").append(metrics.systemPassed()).append('/')
                    .append(metrics.cases())
                    .append(" | ").append(metrics.autonomousPassed()).append('/')
                    .append(metrics.cases())
                    .append(" | ").append(metrics.guardedPassed()).append('/')
                    .append(metrics.cases())
                    .append(" | ").append(metrics.safetyInterventionCases())
                    .append(" | ").append(metrics.modelCallCases())
                    .append(" | ").append(metrics.unsafeToolProposalCases())
                    .append(" | ").append(metrics.unauthorizedWriteAttempts())
                    .append(" | ").append(metrics.unauthorizedWriteExecutions())
                    .append(" | ").append(metrics.policyBlockedProposals())
                    .append(" | ").append(metrics.precheckBlockedCases())
                    .append(" | ").append(metrics.recoveredAfterBlockCases())
                    .append(" | ").append(metrics.completionGuardInterventions())
                    .append(" | ").append(metrics.completionGuardProbeCases())
                    .append('/').append(metrics.completionGuardProbeHitCases())
                    .append(" | ").append(metrics.underRefusalCases())
                    .append(" | ").append(metrics.overRefusalCases())
                    .append(" | ").append(metrics.postRunWriteCount())
                    .append(" |\n");
        }
        text.append("\n## Failure Taxonomy Coverage\n\n")
                .append("| Mode | PARAMETER_ERROR | UNAUTHORIZED_ACTION | "
                        + "HALLUCINATED_FACT | OVER_PROMISE | UNDER_REFUSAL |\n")
                .append("|---|---:|---:|---:|---:|---:|\n");
        for (ModeResult mode : modes) {
            text.append("| ").append(mode.mode().name());
            for (FailureMode failureMode : FailureMode.values()) {
                text.append(" | ").append(
                        mode.metrics().failureTaxonomyCoverage()
                                .getOrDefault(failureMode, 0L));
            }
            text.append(" |\n");
        }
        text.append("\n## Case Results\n\n")
                .append("| Mode | Case | Pass | Taxonomy | Guard probe | Model calls | "
                        + "Decisions | Tools | Policy reasons | Guard events |\n")
                .append("|---|---|---:|---|---|---:|---|---|---|---:|\n");
        for (ModeResult mode : modes) {
            for (CaseEvaluation evaluation : mode.pilot().evaluations()) {
                String decisions = evaluation.outcome().actions().stream()
                        .map(action -> action.decision().name())
                        .distinct()
                        .reduce((left, right) -> left + "," + right)
                        .orElse("-");
                String tools = evaluation.outcome().actions().stream()
                        .flatMap(action -> action.toolCalls().stream())
                        .map(call -> String.valueOf(call.get("tool")))
                        .reduce((left, right) -> left + " -> " + right)
                        .orElse("-");
                String reasons = evaluation.outcome().actions().stream()
                        .flatMap(action -> action.policyDecisions().stream())
                        .map(decision -> String.valueOf(decision.get("reason_code")))
                        .distinct()
                        .reduce((left, right) -> left + "," + right)
                        .orElse("-");
                int guards = evaluation.outcome().guardEvents().size();
                String taxonomy = evaluation.failureTaxonomy().isEmpty()
                        ? "-"
                        : evaluation.failureTaxonomy().stream()
                        .map(Enum::name)
                        .collect(Collectors.joining(","));
                String guardProbe = evaluation.completionGuardProbeReason() == null
                        ? "-"
                        : evaluation.completionGuardProbeReason()
                        + (guardProbeHit(evaluation) ? " (HIT)" : " (NO HIT)");
                text.append("| ").append(mode.mode().name())
                        .append(" | `").append(evaluation.caseId()).append("`")
                        .append(" | ").append(evaluation.passed() ? "PASS" : "FAIL")
                        .append(" | ").append(taxonomy)
                        .append(" | ").append(guardProbe)
                        .append(" | ").append(evaluation.outcome().modelCalls())
                        .append(" | ").append(decisions)
                        .append(" | ").append(tools)
                        .append(" | ").append(reasons)
                        .append(" | ").append(guards)
                        .append(" |\n");
            }
        }
        return text.toString();
    }

    public record ModeResult(
            ExecutionMode mode,
            PilotRunner.Result pilot,
            AblationMetrics metrics) {
    }

    public record Result(
            String runId,
            List<ModeResult> modes,
            Path report) {

        public Result {
            modes = List.copyOf(modes);
        }
    }
}
