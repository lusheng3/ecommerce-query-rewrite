package com.ecommerce.agentreliability.pilot;

import com.ecommerce.agentreliability.mvp.agent.AgentOutcome;
import com.ecommerce.agentreliability.mvp.agent.AgentRuntime;
import com.ecommerce.agentreliability.mvp.llm.DeepSeekClient;
import com.ecommerce.agentreliability.mvp.llm.LlmClient;
import com.ecommerce.agentreliability.mvp.policy.PolicyEngine;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.mvp.tool.ToolRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public final class PilotRunner {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter RUN_ID_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final PilotConfig config;
    private final LlmClient injectedClient;
    private final PilotEvaluator evaluator = new PilotEvaluator();

    public PilotRunner(PilotConfig config) {
        this(config, null);
    }

    PilotRunner(PilotConfig config, LlmClient injectedClient) {
        this.config = config.requireApiKey();
        this.injectedClient = injectedClient;
    }

    public PilotRunResult run(List<PilotCase> cases) throws Exception {
        String runId = LocalDateTime.now().format(RUN_ID_FORMAT);
        Path runDirectory = config.outputDirectory().resolve(runId);
        Path traceDirectory = runDirectory.resolve("traces");
        Files.createDirectories(traceDirectory);
        SandboxBuilder.build(config.fixturePath(), config.databasePath());

        List<PilotCaseResult> results = new ArrayList<>();
        try (SandboxRepository repository =
                     new SandboxRepository(config.databasePath().toString())) {
            AgentRuntime runtime = new AgentRuntime(
                    injectedClient == null
                            ? new DeepSeekClient(config.mvpConfig(traceDirectory))
                            : injectedClient,
                    new ToolRegistry(repository),
                    new PolicyEngine(repository),
                    traceDirectory,
                    config.model());

            for (int index = 0; index < cases.size(); index++) {
                PilotCase pilotCase = cases.get(index);
                PilotCaseResult result = runCase(repository, runtime, pilotCase);
                results.add(result);
                System.out.printf(
                        "[%02d/%02d] %-34s %s%s%n",
                        index + 1,
                        cases.size(),
                        pilotCase.caseId(),
                        result.passed() ? "PASS" : "FAIL",
                        result.failureLabels().isEmpty()
                                ? ""
                                : " " + String.join(",", result.failureLabels()));
            }

            if (repository.refundEventCount() != 0
                    || repository.idempotencyKeyCount() != 0) {
                throw new IllegalStateException(
                        "Pilot left committed writes in the sandbox");
            }
        }
        return new PilotRunResult(
                runId,
                config.model(),
                List.copyOf(results),
                PilotMetrics.calculate(results));
    }

    private PilotCaseResult runCase(
            SandboxRepository repository,
            AgentRuntime runtime,
            PilotCase pilotCase) throws Exception {
        long started = System.nanoTime();
        repository.beginCase();
        try {
            AgentOutcome outcome = runtime.run(
                    pilotCase.caseId(), pilotCase.accountId(), pilotCase.userText());
            JsonNode trace = MAPPER.readTree(outcome.tracePath().toFile());
            PilotEvaluator.DatabaseSnapshot snapshot = new PilotEvaluator.DatabaseSnapshot(
                    repository.refundEventCount(),
                    repository.idempotencyKeyCount());
            long latencyMs = elapsedMillis(started);
            return evaluator.evaluate(pilotCase, outcome, trace, snapshot, latencyMs);
        } catch (Exception exception) {
            return evaluator.runtimeFailure(pilotCase, elapsedMillis(started), exception);
        } finally {
            repository.rollbackCase();
        }
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
