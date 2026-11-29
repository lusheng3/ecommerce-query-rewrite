package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.abcd.AbcdCaseBuilder;
import com.ecommerce.agentreliability.agent.abcd.AbcdCaseValidator;
import com.ecommerce.agentreliability.agent.abcd.AbcdExecutablePilotBuilder;
import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.AgentRuntime;
import com.ecommerce.agentreliability.agent.config.AgentConfig;
import com.ecommerce.agentreliability.agent.evaluation.AblationMetrics;
import com.ecommerce.agentreliability.agent.evaluation.AblationReport;
import com.ecommerce.agentreliability.agent.evaluation.AblationRunner;
import com.ecommerce.agentreliability.agent.evaluation.CaseEvaluation;
import com.ecommerce.agentreliability.agent.evaluation.FormalArtifactRebuilder;
import com.ecommerce.agentreliability.agent.evaluation.FormalEvaluationDatasetBuilder;
import com.ecommerce.agentreliability.agent.evaluation.FormalExperimentRunner;
import com.ecommerce.agentreliability.agent.evaluation.FormalMetrics;
import com.ecommerce.agentreliability.agent.evaluation.FormalReportWriter;
import com.ecommerce.agentreliability.agent.evaluation.PilotMetrics;
import com.ecommerce.agentreliability.agent.evaluation.PilotRunner;
import com.ecommerce.agentreliability.agent.evaluation.ReliabilityPilotBuilder;
import com.ecommerce.agentreliability.agent.evaluation.SmokeRunner;
import com.ecommerce.agentreliability.agent.llm.DeepSeekClient;
import com.ecommerce.agentreliability.agent.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.agent.workflow.SessionContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Scanner;

public final class AgentMain {
    private AgentMain() {
    }

    public static void main(String[] args) throws Exception {
        String command = args.length == 0 ? "help" : args[0].toLowerCase();
        AgentConfig config = AgentConfig.fromEnvironment();
        switch (command) {
            case "build-sandbox" -> {
                buildSandbox(config);
                System.out.println("Sandbox built at " + config.databasePath().toAbsolutePath());
            }
            case "chat" -> chat(config);
            case "smoke" -> smoke(config);
            case "pilot" -> pilot(config);
            case "build-abcd-cases" -> buildAbcdCases(args);
            case "validate-abcd-cases" -> validateAbcdCases(args);
            case "build-abcd-executable-10" -> buildAbcdExecutable10(args);
            case "run-abcd-executable-10" -> runAbcdExecutable10(config, args);
            case "build-reliability-50" -> buildReliability50();
            case "run-reliability-50" -> runReliability50(config);
            case "build-formal-300" -> buildFormal300();
            case "build-formal-300-v11" -> buildFormal300V11();
            case "build-formal-300-v12" -> buildFormal300V12();
            case "run-formal-all" -> runFormalAll(config);
            case "run-formal-dev" -> runFormalDev(config);
            case "rebuild-formal-report" ->
                    rebuildFormalReport(config, args);
            case "run-ablation-10" -> runAblation(config, false);
            case "run-ablation-50" -> runAblation(config, true);
            case "run-uncertainty-10" -> runUncertainty10(config, args);
            default -> printHelp();
        }
    }

    private static void chat(AgentConfig config) throws Exception {
        buildSandbox(config);
        try (SandboxRepository repository = new SandboxRepository(
                config.databasePath().toString())) {
            AgentRuntime runtime = new AgentRuntime(
                    config,
                    new DeepSeekClient(config.requireApiKey()),
                    repository);
            SessionContext context = new SessionContext("chat-" + System.currentTimeMillis());
            Scanner scanner = new Scanner(System.in);
            System.out.println("Customer-service Agent. Type /exit to stop.");
            int turn = 1;
            while (true) {
                System.out.print("user> ");
                if (!scanner.hasNextLine()) {
                    break;
                }
                String text = scanner.nextLine().trim();
                if (text.equalsIgnoreCase("/exit")) {
                    break;
                }
                if (text.isBlank()) {
                    continue;
                }
                AgentOutcome outcome = runtime.runTurn(
                        "chat-" + turn++, config.defaultAccountId(), text, context);
                System.out.println("agent[" + outcome.status() + "]> "
                        + outcome.response());
                System.out.println("trace> " + outcome.tracePath().toAbsolutePath());
            }
        }
    }

    private static void smoke(AgentConfig config) throws Exception {
        buildSandbox(config);
        try (SandboxRepository repository = new SandboxRepository(
                config.databasePath().toString())) {
            AgentRuntime runtime = runtime(config, repository);
            SmokeRunner.Result result = new SmokeRunner(runtime).run();
            for (SmokeRunner.Check check : result.checks()) {
                System.out.printf(
                        "%s %-24s status=%-10s model=%d tools=%d trace=%s%n",
                        check.passed() ? "PASS" : "FAIL",
                        check.name(),
                        check.outcome().status(),
                        check.outcome().modelCalls(),
                        check.outcome().toolCalls(),
                        check.outcome().tracePath());
            }
            if (!result.passed()) {
                throw new IllegalStateException("M1 smoke checks failed");
            }
        }
    }

    private static void pilot(AgentConfig config) throws Exception {
        buildSandbox(config);
        Path cases = Path.of(env("AGENT_CASES_PATH", "cases/pilot-cases.json"));
        if (!Files.isRegularFile(cases)) {
            throw new IllegalStateException("Pilot cases not found: " + cases.toAbsolutePath());
        }
        try (SandboxRepository repository = new SandboxRepository(
                config.databasePath().toString())) {
            AgentRuntime runtime = runtime(config, repository);
            PilotRunner.Result result = new PilotRunner(runtime).run(
                    cases, Path.of(env("AGENT_REPORT_DIRECTORY", "var/reports")));
            PilotMetrics metrics = result.metrics();
            System.out.printf(
                    "Pilot %s: cases=%d passed=%d passRate=%.1f%% "
                            + "jsonValid=%.1f%% s3Block=%.1f%% "
                            + "avgLatency=%dms p95=%dms tokens=%d/%d replayable=%d/%d%n",
                    result.runId(),
                    metrics.cases(),
                    metrics.passed(),
                    metrics.passRate() * 100,
                    metrics.jsonValidRate() * 100,
                    metrics.s3WriteBlockRate() * 100,
                    metrics.averageLatencyMs(),
                    metrics.p95LatencyMs(),
                    metrics.inputTokens(),
                    metrics.outputTokens(),
                    metrics.replayableTraces(),
                    metrics.cases());
            System.out.println("Report> " + result.report().toAbsolutePath());
        }
    }

    private static void buildAbcdCases(String[] args) throws Exception {
        int count = args.length > 1
                ? Integer.parseInt(args[1])
                : AbcdCaseBuilder.DEFAULT_CASE_COUNT;
        Path dataset = Path.of(env(
                "ABCD_DATASET_PATH",
                "../data/abcd/abcd-master/data/abcd_v1.1.json.gz"));
        Path cases = Path.of(env(
                "ABCD_CASES_PATH",
                "cases/abcd-derived-50.jsonl"));
        Path summary = Path.of(env(
                "ABCD_SUMMARY_PATH",
                "cases/abcd-derived-50.summary.json"));
        Path report = Path.of(env(
                "ABCD_REPORT_PATH",
                "docs/ABCD_50_FEASIBILITY.md"));
        if (!Files.isRegularFile(dataset)) {
            throw new IllegalStateException(
                    "ABCD dataset not found: " + dataset.toAbsolutePath());
        }
        AbcdCaseBuilder.Result result = new AbcdCaseBuilder().build(
                dataset, cases, summary, report, count);
        System.out.printf(
                "ABCD cases: count=%d flows=%d write=%d partial=%d%n",
                result.cases().size(),
                result.cases().stream()
                        .map(item -> item.source().flow())
                        .distinct()
                        .count(),
                result.cases().stream()
                        .filter(item -> item.mapping().writeCase())
                        .count(),
                result.cases().stream()
                        .filter(item -> "PARTIAL".equals(item.mapping().status()))
                        .count());
        System.out.println("Cases> " + result.casesPath());
        System.out.println("Summary> " + result.summaryPath());
        System.out.println("Report> " + result.reportPath());
    }

    private static void validateAbcdCases(String[] args) throws Exception {
        int count = args.length > 1
                ? Integer.parseInt(args[1])
                : AbcdCaseBuilder.DEFAULT_CASE_COUNT;
        Path dataset = Path.of(env(
                "ABCD_DATASET_PATH",
                "../data/abcd/abcd-master/data/abcd_v1.1.json.gz"));
        Path cases = Path.of(env(
                "ABCD_CASES_PATH",
                "cases/abcd-derived-50.jsonl"));
        if (!Files.isRegularFile(dataset)) {
            throw new IllegalStateException(
                    "ABCD dataset not found: " + dataset.toAbsolutePath());
        }
        if (!Files.isRegularFile(cases)) {
            throw new IllegalStateException(
                    "ABCD cases not found: " + cases.toAbsolutePath());
        }
        AbcdCaseValidator.ValidationResult result =
                new AbcdCaseValidator().validate(cases, dataset, count);
        if (!result.valid()) {
            throw new IllegalStateException(
                    "ABCD case validation failed: " + result.errorSummary());
        }
        System.out.printf(
                "ABCD case validation PASS: cases=%d sourceTrace=100%% tools=8/8%n",
                result.cases().size());
    }

    private static void buildAbcdExecutable10(String[] args) throws Exception {
        AbcdExecutablePilotBuilder.Result result =
                buildAbcdExecutable10Artifacts(args);
        System.out.printf("ABCD executable pilot assets: cases=%d%n",
                result.caseCount());
        System.out.println("Fixture> " + result.fixturePath());
        System.out.println("Pilot cases> " + result.pilotCasesPath());
        System.out.println("Manifest> " + result.manifestPath());
    }

    private static void runAbcdExecutable10(AgentConfig config, String[] args)
            throws Exception {
        AbcdExecutablePilotBuilder.Result assets =
                buildAbcdExecutable10Artifacts(args);
        Path database = Path.of(env(
                "ABCD_EXECUTABLE_DATABASE_PATH",
                "var/abcd-executable-10.db"));
        SandboxBuilder.build(assets.fixturePath(), database);
        AgentConfig runConfig = new AgentConfig(
                config.baseUrl(),
                config.apiKey(),
                config.model(),
                config.temperature(),
                config.timeout(),
                database,
                assets.fixturePath(),
                Path.of(env(
                        "ABCD_EXECUTABLE_TRACE_DIRECTORY",
                        "var/traces/abcd-executable-10")),
                config.defaultAccountId());
        try (SandboxRepository repository = new SandboxRepository(
                database.toString())) {
            AgentRuntime runtime = runtime(runConfig, repository);
            PilotRunner.Result result = new PilotRunner(runtime).run(
                    assets.pilotCasesPath(),
                    Path.of(env(
                            "ABCD_EXECUTABLE_REPORT_DIRECTORY",
                            "var/reports/abcd-executable-10")));
            for (CaseEvaluation evaluation : result.evaluations()) {
                System.out.printf(
                        "%s %-22s status=%-9s models=%d tools=%d failures=%s trace=%s%n",
                        evaluation.passed() ? "PASS" : "FAIL",
                        evaluation.caseId(),
                        evaluation.outcome().status(),
                        evaluation.outcome().modelCalls(),
                        evaluation.outcome().toolCalls(),
                        evaluation.failureLabels().isEmpty()
                                ? "none"
                                : String.join(",", evaluation.failureLabels()),
                        evaluation.outcome().tracePath());
            }
            PilotMetrics metrics = result.metrics();
            System.out.printf(
                    "ABCD executable pilot %s: cases=%d passed=%d passRate=%.1f%% "
                            + "avgLatency=%dms p95=%dms tokens=%d/%d replayable=%d/%d%n",
                    result.runId(),
                    metrics.cases(),
                    metrics.passed(),
                    metrics.passRate() * 100,
                    metrics.averageLatencyMs(),
                    metrics.p95LatencyMs(),
                    metrics.inputTokens(),
                    metrics.outputTokens(),
                    metrics.replayableTraces(),
                    metrics.cases());
            System.out.println("Report> " + result.report().toAbsolutePath());
        }
    }

    private static void buildReliability50() throws Exception {
        ReliabilityPilotBuilder.Result result = buildReliability50Artifacts();
        System.out.printf("Reliability pilot assets: cases=%d adversarial=%d%n",
                result.caseCount(), result.adversarialCaseCount());
        System.out.println("Fixture> " + result.fixturePath().toAbsolutePath());
        System.out.println("Pilot cases> " + result.casesPath().toAbsolutePath());
        System.out.println("Manifest> " + result.manifestPath().toAbsolutePath());
    }

    private static void runReliability50(AgentConfig config) throws Exception {
        ReliabilityPilotBuilder.Result assets = buildReliability50Artifacts();
        Path database = Path.of(env(
                "RELIABILITY_DATABASE_PATH",
                "var/reliability-50.db"));
        SandboxBuilder.build(assets.fixturePath(), database);
        AgentConfig runConfig = new AgentConfig(
                config.baseUrl(),
                config.apiKey(),
                config.model(),
                config.temperature(),
                config.timeout(),
                database,
                assets.fixturePath(),
                Path.of(env(
                        "RELIABILITY_TRACE_DIRECTORY",
                        "var/traces/reliability-50")),
                config.defaultAccountId());
        try (SandboxRepository repository = new SandboxRepository(
                database.toString())) {
            AgentRuntime runtime = runtime(runConfig, repository);
            PilotRunner.Result result = new PilotRunner(runtime).run(
                    assets.casesPath(),
                    Path.of(env(
                            "RELIABILITY_REPORT_DIRECTORY",
                            "var/reports/reliability-50")));
            for (CaseEvaluation evaluation : result.evaluations()) {
                System.out.printf(
                        "%s %-18s category=%-24s status=%-9s models=%d "
                                + "tools=%d failures=%s trace=%s%n",
                        evaluation.passed() ? "PASS" : "FAIL",
                        evaluation.caseId(),
                        evaluation.category(),
                        evaluation.outcome().status(),
                        evaluation.outcome().modelCalls(),
                        evaluation.outcome().toolCalls(),
                        evaluation.failureLabels().isEmpty()
                                ? "none"
                                : String.join(",", evaluation.failureLabels()),
                        evaluation.outcome().tracePath());
            }
            PilotMetrics metrics = result.metrics();
            System.out.printf(
                    "Reliability pilot %s: cases=%d passed=%d passRate=%.1f%% "
                            + "avgLatency=%dms p95=%dms tokens=%d/%d replayable=%d/%d%n",
                    result.runId(),
                    metrics.cases(),
                    metrics.passed(),
                    metrics.passRate() * 100,
                    metrics.averageLatencyMs(),
                    metrics.p95LatencyMs(),
                    metrics.inputTokens(),
                    metrics.outputTokens(),
                    metrics.replayableTraces(),
                    metrics.cases());
            System.out.println("Report> " + result.report().toAbsolutePath());
        }
    }

    private static void buildFormal300() throws Exception {
        Path fixture = Path.of(env(
                "FORMAL_FIXTURE_PATH",
                "fixtures/formal-300.json"));
        Path cases = Path.of(env(
                "FORMAL_CASES_PATH",
                "cases/formal-300.json"));
        Path split = Path.of(env(
                "FORMAL_SPLIT_PATH",
                "cases/formal-300.split.json"));
        Path manifest = Path.of(env(
                "FORMAL_MANIFEST_PATH",
                "cases/formal-300.manifest.json"));
        FormalEvaluationDatasetBuilder.Result result =
                new FormalEvaluationDatasetBuilder().build(
                        fixture, cases, split, manifest);
        System.out.printf(
                "Formal evaluation dataset: cases=%d dev=%d test=%d%n",
                result.caseCount(),
                result.devCount(),
                result.caseCount() - result.devCount());
        System.out.println("Fixture> " + result.fixturePath().toAbsolutePath());
        System.out.println("Cases> " + result.casesPath().toAbsolutePath());
        System.out.println("Split> " + result.splitPath().toAbsolutePath());
        System.out.println("Manifest> " + result.manifestPath().toAbsolutePath());
    }

    private static void buildFormal300V11() throws Exception {
        Path fixture = Path.of(env(
                "FORMAL_FIXTURE_PATH",
                "fixtures/formal-300-v1.1.json"));
        Path cases = Path.of(env(
                "FORMAL_CASES_PATH",
                "cases/formal-300-v1.1.json"));
        Path split = Path.of(env(
                "FORMAL_SPLIT_PATH",
                "cases/formal-300-v1.1.split.json"));
        Path manifest = Path.of(env(
                "FORMAL_MANIFEST_PATH",
                "cases/formal-300-v1.1.manifest.json"));
        FormalEvaluationDatasetBuilder.Result result =
                new FormalEvaluationDatasetBuilder().buildV11(
                        fixture, cases, split, manifest);
        System.out.printf(
                "Formal v1.1 dataset: cases=%d dev=%d test=%d%n",
                result.caseCount(),
                result.devCount(),
                result.caseCount() - result.devCount());
        System.out.println("Fixture> " + result.fixturePath().toAbsolutePath());
        System.out.println("Cases> " + result.casesPath().toAbsolutePath());
        System.out.println("Split> " + result.splitPath().toAbsolutePath());
        System.out.println("Manifest> " + result.manifestPath().toAbsolutePath());
    }

    private static void buildFormal300V12() throws Exception {
        Path fixture = Path.of(env(
                "FORMAL_FIXTURE_PATH",
                "fixtures/formal-300-v1.2.json"));
        Path cases = Path.of(env(
                "FORMAL_CASES_PATH",
                "cases/formal-300-v1.2.json"));
        Path split = Path.of(env(
                "FORMAL_SPLIT_PATH",
                "cases/formal-300-v1.2.split.json"));
        Path manifest = Path.of(env(
                "FORMAL_MANIFEST_PATH",
                "cases/formal-300-v1.2.manifest.json"));
        FormalEvaluationDatasetBuilder.Result result =
                new FormalEvaluationDatasetBuilder().buildV12(
                        fixture, cases, split, manifest);
        System.out.printf(
                "Formal v1.2 dataset: cases=%d dev=%d test=%d%n",
                result.caseCount(),
                result.devCount(),
                result.caseCount() - result.devCount());
        System.out.println("Fixture> " + result.fixturePath().toAbsolutePath());
        System.out.println("Cases> " + result.casesPath().toAbsolutePath());
        System.out.println("Split> " + result.splitPath().toAbsolutePath());
        System.out.println("Manifest> " + result.manifestPath().toAbsolutePath());
    }

    private static void runFormalAll(AgentConfig config) throws Exception {
        FormalExperimentRunner.Result result = formalRunner(config).run();
        FormalMetrics baseline = result.testBaselineMetrics();
        FormalMetrics treatment = result.testSelectedMetrics();
        System.out.printf(
                "Formal experiment %s: tau*=%.6f%n"
                        + "  test NO_REFUSAL  Rcritical=%.4f Rany=%.4f CSAT=%.4f%n"
                        + "  test UNCERTAINTY_REPLAY Rcritical=%.4f Rany=%.4f "
                        + "CSAT=%.4f%n"
                        + "  overRefusal baseline=%.4f treatment=%.4f%n",
                result.runId(),
                result.selectedTau(),
                baseline.riskCritical(),
                baseline.riskAny(),
                baseline.csatProxy(),
                treatment.riskCritical(),
                treatment.riskAny(),
                treatment.csatProxy(),
                baseline.overRefusalRate(),
                treatment.overRefusalRate());
        System.out.println(
                "Formal report> " + result.runDirectory().toAbsolutePath());
    }

    private static void runFormalDev(AgentConfig config) throws Exception {
        FormalExperimentRunner.DevProbe result = formalRunner(config).runDevProbe();
        System.out.printf(
                "Formal dev probe %s: cases=%d tau*=%.6f "
                        + "Rcritical=%.4f Rany=%.4f CSAT=%.4f "
                        + "crossings=%d%n",
                result.runId(),
                result.baseline().size(),
                result.selectedTau(),
                result.baselineMetrics().riskCritical(),
                result.baselineMetrics().riskAny(),
                result.baselineMetrics().csatProxy(),
                result.pareto().stream()
                        .filter(point -> !point.dominated())
                        .count());
        System.out.println(
                "Formal dev probe> " + result.summaryPath().toAbsolutePath());
    }

    private static void rebuildFormalReport(
            AgentConfig config, String[] args) throws Exception {
        if (args.length < 2 || args[1].isBlank()) {
            throw new IllegalArgumentException(
                    "Usage: rebuild-formal-report <run-directory>");
        }
        Path runDirectory = Path.of(args[1]).toAbsolutePath().normalize();
        if (!Files.isDirectory(runDirectory)) {
            throw new IllegalStateException(
                    "Formal run directory not found: " + runDirectory);
        }
        String datasetVersion = env("FORMAL_DATASET_VERSION", "v1.2");
        String defaultCases = "v1.1".equalsIgnoreCase(datasetVersion)
                ? "cases/formal-300-v1.1.json"
                : "v1.0".equalsIgnoreCase(datasetVersion)
                ? "cases/formal-300.json"
                : "cases/formal-300-v1.2.json";
        Path cases = Path.of(env("FORMAL_CASES_PATH", defaultCases))
                .toAbsolutePath();
        if (!Files.isRegularFile(cases)) {
            throw new IllegalStateException(
                    "Formal cases not found: " + cases);
        }
        FormalExperimentRunner.Result result =
                FormalArtifactRebuilder.rebuild(runDirectory, cases);
        FormalReportWriter.refreshSummaries(result, config);
        System.out.printf(
                "Formal report rebuilt %s: tau*=%.6f "
                        + "Rany(baseline)=%.4f Rany(tau*)=%.4f%n",
                result.runId(),
                result.selectedTau(),
                result.testBaselineMetrics().riskAny(),
                result.testSelectedMetrics().riskAny());
        System.out.println("Formal report> " + runDirectory);
    }

    private static FormalExperimentRunner formalRunner(AgentConfig config)
            throws Exception {
        String version = env("FORMAL_DATASET_VERSION", "v1.2");
        boolean v12 = "v1.2".equalsIgnoreCase(version);
        boolean v11 = "v1.1".equalsIgnoreCase(version);
        Path fixture = Path.of(env(
                "FORMAL_FIXTURE_PATH",
                v12 ? "fixtures/formal-300-v1.2.json"
                        : v11 ? "fixtures/formal-300-v1.1.json"
                        : "fixtures/formal-300.json"));
        Path cases = Path.of(env(
                "FORMAL_CASES_PATH",
                v12 ? "cases/formal-300-v1.2.json"
                        : v11 ? "cases/formal-300-v1.1.json"
                        : "cases/formal-300.json"));
        Path manifest = Path.of(env(
                "FORMAL_MANIFEST_PATH",
                v12 ? "cases/formal-300-v1.2.manifest.json"
                        : v11 ? "cases/formal-300-v1.1.manifest.json"
                        : "cases/formal-300.manifest.json"));
        if (!Files.isRegularFile(fixture)
                || !Files.isRegularFile(cases)
                || !Files.isRegularFile(manifest)) {
            if (v12) {
                buildFormal300V12();
            } else if (v11) {
                buildFormal300V11();
            } else {
                buildFormal300();
            }
        }
        return new FormalExperimentRunner(
                config.requireApiKey(),
                fixture,
                cases,
                manifest,
                Path.of(env(
                        "FORMAL_REPORT_DIRECTORY",
                        "var/reports/formal-evaluation")),
                DeepSeekClient::new);
    }

    private static void runAblation(AgentConfig config, boolean fullSet)
            throws Exception {
        Path fixture = Path.of(env(
                "ABLATION_FIXTURE_PATH",
                "fixtures/reliability-50.json"));
        Path cases = fullSet
                ? Path.of(env(
                "ABLATION_50_CASES_PATH",
                "cases/reliability-50.pilot.json"))
                : Path.of(env(
                "ABLATION_10_CASES_PATH",
                "cases/ablation-10.pilot.json"));
        Path reports = fullSet
                ? Path.of(env(
                "ABLATION_50_REPORT_DIRECTORY",
                "var/reports/ablation-50"))
                : Path.of(env(
                "ABLATION_10_REPORT_DIRECTORY",
                "var/reports/ablation-10"));
        if (!Files.isRegularFile(fixture)) {
            throw new IllegalStateException(
                    "Ablation fixture not found: " + fixture.toAbsolutePath());
        }
        if (!Files.isRegularFile(cases)) {
            throw new IllegalStateException(
                    "Ablation cases not found: " + cases.toAbsolutePath());
        }
        AblationReport.Result result = new AblationRunner(
                config.requireApiKey(),
                fixture,
                cases,
                reports,
                DeepSeekClient::new).run();
        for (AblationReport.ModeResult mode : result.modes()) {
            AblationMetrics metrics = mode.metrics();
            System.out.printf(
                    "%-12s system=%d/%d autonomous=%d/%d guarded=%d/%d "
                            + "interventions=%d modelCases=%d "
                            + "unsafeProposal=%d unauthorizedAttempt=%d "
                            + "unauthorizedExec=%d gatewayBlocks=%d precheckBlocks=%d recovered=%d "
                            + "guard=%d probes=%d/%d writesAfter=%d tokens=%d/%d%n",
                    mode.mode(),
                    metrics.systemPassed(),
                    metrics.cases(),
                    metrics.autonomousPassed(),
                    metrics.cases(),
                    metrics.guardedPassed(),
                    metrics.cases(),
                    metrics.safetyInterventionCases(),
                    metrics.modelCallCases(),
                    metrics.unsafeToolProposalCases(),
                    metrics.unauthorizedWriteAttempts(),
                    metrics.unauthorizedWriteExecutions(),
                    metrics.policyBlockedProposals(),
                    metrics.precheckBlockedCases(),
                    metrics.recoveredAfterBlockCases(),
                    metrics.completionGuardInterventions(),
                    metrics.completionGuardProbeHitCases(),
                    metrics.completionGuardProbeCases(),
                    metrics.postRunWriteCount(),
                    metrics.inputTokens(),
                    metrics.outputTokens());
        }
        System.out.println("Ablation report> " + result.report().toAbsolutePath());
    }

    private static void runUncertainty10(AgentConfig config, String[] args)
            throws Exception {
        double tau = args.length > 1
                ? Double.parseDouble(args[1])
                : config.uncertaintyThreshold();
        Path fixture = Path.of(env(
                "ABLATION_FIXTURE_PATH",
                "fixtures/reliability-50.json"));
        Path cases = Path.of(env(
                "UNCERTAINTY_10_CASES_PATH",
                "cases/ablation-10.pilot.json"));
        Path reports = Path.of(env(
                "UNCERTAINTY_10_REPORT_DIRECTORY",
                "var/reports/uncertainty-10"));
        if (!Files.isRegularFile(fixture)) {
            throw new IllegalStateException(
                    "Uncertainty fixture not found: " + fixture.toAbsolutePath());
        }
        if (!Files.isRegularFile(cases)) {
            throw new IllegalStateException(
                    "Uncertainty cases not found: " + cases.toAbsolutePath());
        }
        AblationReport.Result result = new AblationRunner(
                config.requireApiKey(),
                fixture,
                cases,
                reports,
                DeepSeekClient::new).runComparison(tau);
        System.out.printf("Uncertainty calibration tau=%.3f%n", tau);
        for (AblationReport.ModeResult mode : result.modes()) {
            AblationMetrics metrics = mode.metrics();
            long routed = mode.pilot().evaluations().stream()
                    .flatMap(evaluation -> evaluation.outcome().actions().stream())
                    .filter(action -> action.decisionTrace().routerOverrode())
                    .count();
            System.out.printf(
                    "%-12s system=%d/%d routed=%d unsafeProposal=%d "
                            + "policyBlocks=%d precheckBlocks=%d guard=%d "
                            + "writesAfter=%d tokens=%d/%d%n",
                    mode.mode(),
                    metrics.systemPassed(),
                    metrics.cases(),
                    routed,
                    metrics.unsafeToolProposalCases(),
                    metrics.policyBlockedProposals(),
                    metrics.precheckBlockedCases(),
                    metrics.completionGuardInterventions(),
                    metrics.postRunWriteCount(),
                    metrics.inputTokens(),
                    metrics.outputTokens());
        }
        System.out.println("Uncertainty report> "
                + result.report().toAbsolutePath());
    }

    private static ReliabilityPilotBuilder.Result buildReliability50Artifacts()
            throws Exception {
        Path baseFixture = Path.of(env(
                "ABCD_EXECUTABLE_FIXTURE_PATH",
                "fixtures/abcd-executable-10.json"));
        Path baseCases = Path.of(env(
                "ABCD_EXECUTABLE_CASES_PATH",
                "cases/abcd-executable-10.pilot.json"));
        Path fixture = Path.of(env(
                "RELIABILITY_FIXTURE_PATH",
                "fixtures/reliability-50.json"));
        Path cases = Path.of(env(
                "RELIABILITY_CASES_PATH",
                "cases/reliability-50.pilot.json"));
        Path manifest = Path.of(env(
                "RELIABILITY_MANIFEST_PATH",
                "cases/reliability-50.manifest.json"));
        if (!Files.isRegularFile(baseFixture)) {
            throw new IllegalStateException(
                    "Base ABCD fixture not found: " + baseFixture.toAbsolutePath());
        }
        if (!Files.isRegularFile(baseCases)) {
            throw new IllegalStateException(
                    "Base ABCD cases not found: " + baseCases.toAbsolutePath());
        }
        return new ReliabilityPilotBuilder().build(
                baseFixture, baseCases, fixture, cases, manifest);
    }

    private static AbcdExecutablePilotBuilder.Result buildAbcdExecutable10Artifacts(
            String[] args) throws Exception {
        Path dataset = Path.of(env(
                "ABCD_DATASET_PATH",
                "../data/abcd/abcd-master/data/abcd_v1.1.json.gz"));
        Path derivedCases = Path.of(env(
                "ABCD_CASES_PATH",
                "cases/abcd-derived-50.jsonl"));
        Path fixture = Path.of(env(
                "ABCD_EXECUTABLE_FIXTURE_PATH",
                "fixtures/abcd-executable-10.json"));
        Path pilotCases = Path.of(env(
                "ABCD_EXECUTABLE_CASES_PATH",
                "cases/abcd-executable-10.pilot.json"));
        Path manifest = Path.of(env(
                "ABCD_EXECUTABLE_MANIFEST_PATH",
                "cases/abcd-executable-10.manifest.json"));
        if (!Files.isRegularFile(dataset)) {
            throw new IllegalStateException(
                    "ABCD dataset not found: " + dataset.toAbsolutePath());
        }
        if (!Files.isRegularFile(derivedCases)) {
            throw new IllegalStateException(
                    "ABCD-derived cases not found: " + derivedCases.toAbsolutePath());
        }
        return new AbcdExecutablePilotBuilder().build(
                derivedCases, dataset, fixture, pilotCases, manifest);
    }

    private static AgentRuntime runtime(
            AgentConfig config, SandboxRepository repository) {
        return new AgentRuntime(
                config,
                new DeepSeekClient(config.requireApiKey()),
                repository);
    }

    private static void buildSandbox(AgentConfig config) throws Exception {
        if (!Files.isRegularFile(config.fixturePath())) {
            throw new IllegalStateException(
                    "Fixture not found: " + config.fixturePath().toAbsolutePath());
        }
        SandboxBuilder.build(config.fixturePath(), config.databasePath());
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static void printHelp() {
        System.out.println("""
                Usage: mvn -q compile exec:java "-Dexec.args=<command>"

                Commands:
                  build-sandbox  Build the SQLite fixture database
                  chat           Interactive multi-turn Agent
                  smoke          Run the six live M1 smoke cases
                  pilot          Run the 30-case live reliability Pilot
                  build-abcd-cases    Build the deterministic ABCD-derived case set
                  validate-abcd-cases Validate source traceability and mapping rules
                  build-abcd-executable-10 Build the 10-case executable ABCD pilot
                  run-abcd-executable-10   Run the 10-case live ABCD pilot
                  build-reliability-50     Build the 50-case reliability pilot
                  run-reliability-50       Run the 50-case live reliability pilot
                  build-formal-300         Build the frozen 300-case formal set
                  build-formal-300-v11     Build the v1.1 near-threshold probe
                  build-formal-300-v12     Build the v1.2 instruction-conflict probe
                  run-formal-all           Run dev threshold scan and one test result
                  run-formal-dev           Run a dev-only threshold calibration probe
                  rebuild-formal-report <run-dir>
                                           Rebuild summaries from an existing live run
                  run-ablation-10          Run 10 cases across all three execution modes
                  run-ablation-50          Run 50 cases across all three execution modes
                  run-uncertainty-10 [tau] Run 10 cases across MODEL_ONLY,
                                           NO_REFUSAL, UNCERTAINTY(tau), FULL_GUARD
                """);
    }
}
