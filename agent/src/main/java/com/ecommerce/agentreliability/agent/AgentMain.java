package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.AgentRuntime;
import com.ecommerce.agentreliability.agent.config.AgentConfig;
import com.ecommerce.agentreliability.agent.evaluation.PilotMetrics;
import com.ecommerce.agentreliability.agent.evaluation.PilotRunner;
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
                """);
    }
}
