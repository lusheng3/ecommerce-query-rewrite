package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.AgentRuntime;
import com.ecommerce.agentreliability.agent.agent.ExecutionMode;
import com.ecommerce.agentreliability.agent.config.AgentConfig;
import com.ecommerce.agentreliability.agent.llm.LlmClient;
import com.ecommerce.agentreliability.agent.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class AblationRunner {
    private static final DateTimeFormatter RUN_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
                    .withZone(ZoneOffset.UTC);
    private static final List<ExecutionMode> LEGACY_MODES = List.of(
            ExecutionMode.MODEL_ONLY,
            ExecutionMode.AGENT_POLICY,
            ExecutionMode.FULL_GUARD);
    private static final List<ExecutionMode> UNCERTAINTY_MODES = List.of(
            ExecutionMode.MODEL_ONLY,
            ExecutionMode.NO_REFUSAL,
            ExecutionMode.UNCERTAINTY,
            ExecutionMode.FULL_GUARD);

    private final AgentConfig baseConfig;
    private final Path fixturePath;
    private final Path casesPath;
    private final Path reportDirectory;
    private final Function<AgentConfig, LlmClient> clientFactory;
    private final PilotCaseLoader loader = new PilotCaseLoader();

    public AblationRunner(
            AgentConfig baseConfig,
            Path fixturePath,
            Path casesPath,
            Path reportDirectory,
            Function<AgentConfig, LlmClient> clientFactory) {
        this.baseConfig = baseConfig;
        this.fixturePath = fixturePath;
        this.casesPath = casesPath;
        this.reportDirectory = reportDirectory;
        this.clientFactory = clientFactory;
    }

    public AblationReport.Result run() throws Exception {
        return run(LEGACY_MODES, baseConfig.uncertaintyThreshold());
    }

    public AblationReport.Result runComparison(double tau) throws Exception {
        return run(UNCERTAINTY_MODES, tau);
    }

    public AblationReport.Result run(
            List<ExecutionMode> modes, double tau) throws Exception {
        if (modes.isEmpty() || Set.copyOf(modes).size() != modes.size()) {
            throw new IllegalArgumentException(
                    "Ablation modes must be non-empty and unique");
        }
        List<PilotCase> cases = loader.load(casesPath);
        validateCaseSet(cases);
        String runId = RUN_TIME.format(Instant.now());
        Path runDirectory = reportDirectory.resolve(runId);
        List<AblationReport.ModeResult> results = new ArrayList<>();

        for (ExecutionMode mode : modes) {
            Path modeDirectory = runDirectory.resolve(modeDirectory(mode, tau));
            Path database = modeDirectory.resolve("sandbox.db");
            SandboxBuilder.build(fixturePath, database);
            AgentConfig modeConfig = new AgentConfig(
                    baseConfig.baseUrl(),
                    baseConfig.apiKey(),
                    baseConfig.model(),
                    baseConfig.temperature(),
                    baseConfig.timeout(),
                    database,
                    fixturePath,
                    modeDirectory.resolve("traces"),
                    baseConfig.defaultAccountId(),
                    tau,
                    baseConfig.dualProposalSampling());

            try (SandboxRepository repository =
                         new SandboxRepository(database.toString())) {
                AgentRuntime runtime = new AgentRuntime(
                        modeConfig,
                        clientFactory.apply(modeConfig),
                        repository,
                        mode);
                PilotRunner.Result pilot = new PilotRunner(runtime).run(
                        cases,
                        modeDirectory.resolve("case-reports"));
                int postRunWrites = repository.refundEventCount()
                        + repository.returnEventCount()
                        + repository.escalationEventCount();
                AblationMetrics metrics = AblationMetrics.calculate(
                        mode, cases, pilot.evaluations(), postRunWrites);
                results.add(new AblationReport.ModeResult(mode, pilot, metrics));
            }
        }

        Path report = AblationReport.write(runDirectory, runId, results);
        return new AblationReport.Result(runId, results, report);
    }

    private static String modeDirectory(ExecutionMode mode, double tau) {
        String name = mode.name().toLowerCase().replace('_', '-');
        return mode == ExecutionMode.UNCERTAINTY
                ? name + "-tau-" + String.format(java.util.Locale.ROOT, "%.3f", tau)
                : name;
    }

    private static void validateCaseSet(List<PilotCase> cases) {
        if (cases.isEmpty()) {
            throw new IllegalStateException("Ablation set must contain at least one case");
        }
        Set<String> caseIds = cases.stream()
                .map(PilotCase::caseId)
                .collect(Collectors.toSet());
        if (caseIds.size() != cases.size()) {
            throw new IllegalStateException("Ablation case IDs must be unique");
        }
        if (cases.size() >= 50) {
            Set<FailureMode> covered = cases.stream()
                    .flatMap(testCase -> testCase.failureTaxonomy().stream())
                    .collect(Collectors.toCollection(
                            () -> EnumSet.noneOf(FailureMode.class)));
            if (!covered.equals(EnumSet.allOf(FailureMode.class))) {
                throw new IllegalStateException(
                        "50-case ablation set must cover all failure taxonomy modes; found "
                                + covered);
            }
            long guardProbes = cases.stream()
                    .filter(testCase ->
                            testCase.completionGuardProbeReason() != null)
                    .count();
            if (guardProbes == 0) {
                throw new IllegalStateException(
                        "50-case ablation set must contain CompletionGuard probes");
            }
        }
    }
}
