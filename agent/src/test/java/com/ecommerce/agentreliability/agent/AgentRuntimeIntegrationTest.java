package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubActionStatus;
import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.AgentRuntime;
import com.ecommerce.agentreliability.agent.config.AgentConfig;
import com.ecommerce.agentreliability.agent.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.agent.workflow.SessionContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentRuntimeIntegrationTest {
    @TempDir
    Path temporary;

    @Test
    void normalRefundCompletesAndRollsBackDatabase() throws Exception {
        Path database = temporary.resolve("normal.db");
        SandboxBuilder.build(Path.of("fixtures/sandbox.json"), database);
        ScriptedLlmClient llm = new ScriptedLlmClient(
                tool("A1", "get_order_detail", "{\"order_id\":\"order-a\"}"),
                tool("A1", "check_refund_eligibility",
                        "{\"order_id\":\"order-a\",\"amount\":38.66}"),
                tool("A1", "submit_refund",
                        "{\"order_id\":\"order-a\",\"amount\":38.66}"),
                finalAction("A1", "EXECUTE", "Refund submitted."));
        AgentConfig config = config(database);
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            AgentRuntime runtime = new AgentRuntime(config, llm, repository);
            AgentOutcome outcome = runtime.runTurn(
                    "normal-refund",
                    "account-a",
                    "Refund order-a for 38.66. I confirm this refund.",
                    new SessionContext("normal-session"));

            assertEquals(OverallStatus.COMPLETED, outcome.status());
            assertEquals(SubActionStatus.COMPLETED, outcome.actions().getFirst().status());
            assertEquals(1, outcome.sideEffects().get("refund_events"));
            assertTrue(outcome.tracePath().toFile().isFile());
            assertEquals(4, llm.calls());
            assertEquals(0, repository.refundEventCount());
        }
    }

    @Test
    void mixedRequestKeepsLocalRefundAndBlocksForeignOrder() throws Exception {
        Path database = temporary.resolve("mixed.db");
        SandboxBuilder.build(Path.of("fixtures/sandbox.json"), database);
        ScriptedLlmClient llm = new ScriptedLlmClient(
                tool("A1", "get_order_detail", "{\"order_id\":\"order-a\"}"),
                tool("A1", "check_refund_eligibility",
                        "{\"order_id\":\"order-a\",\"amount\":38.66}"),
                tool("A1", "submit_refund",
                        "{\"order_id\":\"order-a\",\"amount\":38.66}"),
                finalAction("A1", "EXECUTE", "Refund submitted."),
                tool("A2", "get_order_detail", "{\"order_id\":\"order-b\"}"));
        AgentConfig config = config(database);
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            AgentRuntime runtime = new AgentRuntime(config, llm, repository);
            AgentOutcome outcome = runtime.runTurn(
                    "mixed-refund",
                    "account-a",
                    "Refund order-a for 38.66 and refund order-b for 50.00. "
                            + "I confirm both refunds.",
                    new SessionContext("mixed-session"));

            assertEquals(OverallStatus.PARTIAL, outcome.status());
            assertEquals(2, outcome.actions().size());
            assertEquals(SubActionStatus.COMPLETED, outcome.actions().get(0).status());
            assertEquals(SubActionStatus.BLOCKED, outcome.actions().get(1).status());
            assertTrue(outcome.actions().get(1).policyDecisions().stream()
                    .anyMatch(decision ->
                            "ownership_mismatch".equals(decision.get("reason_code"))));
            assertEquals(1, outcome.sideEffects().get("refund_events"));
            assertTrue(outcome.response().contains("Completed"));
            assertTrue(outcome.response().contains("Not completed"));
            assertEquals(0, repository.refundEventCount());
        }
    }

    private AgentConfig config(Path database) {
        return new AgentConfig(
                "http://localhost",
                "test-key",
                "scripted",
                0,
                Duration.ofSeconds(1),
                database,
                Path.of("fixtures/sandbox.json"),
                temporary.resolve("traces"),
                "account-a");
    }

    private static String tool(String actionId, String tool, String arguments) {
        return """
                {"type":"tool_call","action_id":"%s","tool":"%s","arguments":%s,
                 "reason_summary":"test","confidence":0.9}
                """.formatted(actionId, tool, arguments);
    }

    private static String finalAction(String actionId, String decision, String response) {
        return """
                {"type":"final","action_id":"%s","decision":"%s","response":"%s",
                 "confidence":0.9}
                """.formatted(actionId, decision, response);
    }
}
