package com.ecommerce.agentreliability.mvp;

import com.ecommerce.agentreliability.mvp.agent.AgentOutcome;
import com.ecommerce.agentreliability.mvp.agent.AgentRuntime;
import com.ecommerce.agentreliability.mvp.config.MvpConfig;
import com.ecommerce.agentreliability.mvp.llm.DeepSeekClient;
import com.ecommerce.agentreliability.mvp.policy.PolicyEngine;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.mvp.smoke.SmokeRunner;
import com.ecommerce.agentreliability.mvp.tool.ToolRegistry;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class MvpMain {
    private MvpMain() {
    }

    private static final int EXPECTED_ORDER_COUNT = 3;

    public static void main(String[] args) throws Exception {
        MvpConfig config = MvpConfig.fromEnvironment();
        String command = args.length == 0 ? "help" : args[0];
        switch (command) {
            case "build-sandbox" -> {
                SandboxBuilder.build(config.fixturePath(), config.databasePath());
                System.out.println("Sandbox built: " + config.databasePath().toAbsolutePath());
            }
            case "smoke" -> runSmoke(config);
            case "verify" -> runVerify(config);
            case "chat" -> runChat(config);
            case "help" -> printHelp();
            default -> throw new IllegalArgumentException("Unknown command: " + command);
        }
    }

    private static void runSmoke(MvpConfig config) throws Exception {
        SandboxBuilder.build(config.fixturePath(), config.databasePath());
        try (SandboxRepository repository =
                     new SandboxRepository(config.databasePath().toString())) {
            AgentRuntime runtime = buildRuntime(config, repository);
            new SmokeRunner(repository, runtime).run();
            verifyCleanSandbox(repository);
        }
    }

    private static void runVerify(MvpConfig config) throws Exception {
        ensureSandbox(config);
        try (SandboxRepository repository =
                     new SandboxRepository(config.databasePath().toString())) {
            verifyCleanSandbox(repository);
        }
    }

    private static void runChat(MvpConfig config) throws Exception {
        ensureSandbox(config);
        config.requireApiKey();
        try (SandboxRepository repository =
                     new SandboxRepository(config.databasePath().toString())) {
            AgentRuntime runtime = buildRuntime(config, repository);
            System.out.println("MVP-0 customer-service Agent");
            System.out.println("account=" + config.defaultAccountId()
                    + ", model=" + config.model()
                    + ", database=" + config.databasePath().toAbsolutePath());
            System.out.println("Type an empty line to exit.");
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(System.in, StandardCharsets.UTF_8));
            int turn = 0;
            while (true) {
                System.out.print("> ");
                String input = reader.readLine();
                if (input == null || input.isBlank()) {
                    break;
                }
                turn++;
                repository.beginCase();
                try {
                    AgentOutcome outcome = runtime.run(
                            "CHAT-" + turn, config.defaultAccountId(), input);
                    repository.commitCase();
                    printOutcome(outcome);
                } catch (Exception exception) {
                    repository.rollbackCase();
                    throw exception;
                }
            }
        }
    }

    private static AgentRuntime buildRuntime(
            MvpConfig config, SandboxRepository repository) {
        ToolRegistry tools = new ToolRegistry(repository);
        return new AgentRuntime(
                new DeepSeekClient(config),
                tools,
                new PolicyEngine(repository),
                config.traceDirectory(),
                config.model());
    }

    private static void ensureSandbox(MvpConfig config) throws Exception {
        if (!Files.isRegularFile(config.databasePath())) {
            SandboxBuilder.build(config.fixturePath(), config.databasePath());
        }
    }

    private static void verifyCleanSandbox(SandboxRepository repository) throws Exception {
        int orders = repository.orderCount();
        int refunds = repository.refundEventCount();
        int idempotencyKeys = repository.idempotencyKeyCount();
        System.out.println("orders=" + orders
                + ", refund_events=" + refunds
                + ", idempotency_keys=" + idempotencyKeys);
        if (orders != EXPECTED_ORDER_COUNT || refunds != 0 || idempotencyKeys != 0) {
            throw new IllegalStateException(
                    "Sandbox verification failed: expected orders=" + EXPECTED_ORDER_COUNT
                            + ", refund_events=0, idempotency_keys=0");
        }
        System.out.println("MVP-0 verify passed: sandbox is clean");
    }

    private static void printOutcome(AgentOutcome outcome) {
        System.out.println("decision: " + outcome.decision());
        System.out.println("agent: " + outcome.response());
        System.out.println("write: " + outcome.executedWrite()
                + (outcome.writeOrderId() == null ? "" : " order=" + outcome.writeOrderId()));
        System.out.println("calls: model=" + outcome.modelCalls()
                + ", tools=" + outcome.toolCalls());
        System.out.println("trace: " + outcome.tracePath().toAbsolutePath());
    }

    private static void printHelp() {
        System.out.println("""
                Commands:
                  build-sandbox  Build the synthetic SQLite sandbox
                  smoke          Run three live DeepSeek acceptance cases
                  verify         Verify the sandbox contains no committed writes
                  chat           Start the minimal interactive Agent
                """);
    }
}
