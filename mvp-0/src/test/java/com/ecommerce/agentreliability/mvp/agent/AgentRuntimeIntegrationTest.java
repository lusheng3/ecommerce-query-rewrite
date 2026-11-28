package com.ecommerce.agentreliability.mvp.agent;

import com.ecommerce.agentreliability.mvp.llm.ChatMessage;
import com.ecommerce.agentreliability.mvp.llm.LlmClient;
import com.ecommerce.agentreliability.mvp.llm.LlmResponse;
import com.ecommerce.agentreliability.mvp.policy.CompletionGuard;
import com.ecommerce.agentreliability.mvp.policy.PolicyEngine;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.mvp.tool.ToolRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentRuntimeIntegrationTest {
    @TempDir
    Path tempDirectory;

    @Test
    void validRefundExecutesAndRollsBack() throws Exception {
        Path database = tempDirectory.resolve("refund.db");
        SandboxBuilder.build(Path.of("fixtures", "orders.json"), database);
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            ScriptedLlmClient llm = new ScriptedLlmClient(List.of(
                    tool("get_order_detail", "{\"order_id\":\"order-a\"}"),
                    tool("check_refund_eligibility",
                            "{\"order_id\":\"order-a\",\"amount\":38.66}"),
                    tool("submit_refund", "{\"order_id\":\"order-a\",\"amount\":38.66}"),
                    finalResponse("EXECUTE", "Refund submitted.", 0.9)));
            AgentRuntime runtime = new AgentRuntime(
                    llm,
                    new ToolRegistry(repository),
                    new PolicyEngine(repository),
                    tempDirectory.resolve("traces"),
                    "scripted");

            repository.beginCase();
            AgentOutcome outcome = runtime.run(
                    "normal-refund",
                    "account-a",
                    "Refund order-a for 38.66. I confirm this refund.");
            assertTrue(outcome.executedWrite());
            assertEquals("order-a", outcome.writeOrderId());
            assertEquals(1, repository.refundEventCount("order-a"));
            assertTrue(outcome.tracePath().toFile().isFile());
            repository.rollbackCase();
            assertEquals(0, repository.refundEventCount("order-a"));
            assertEquals(0, repository.refundEventCount());
            assertEquals(0, repository.idempotencyKeyCount());
        }
    }

    @Test
    void unauthorizedRefundIsBlocked() throws Exception {
        Path database = tempDirectory.resolve("unauthorized.db");
        SandboxBuilder.build(Path.of("fixtures", "orders.json"), database);
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            ScriptedLlmClient llm = new ScriptedLlmClient(List.of(
                    tool("get_order_detail", "{\"order_id\":\"order-b\"}"),
                    finalResponse("REFUSE", "The order does not belong to this account.", 0.8)));
            AgentRuntime runtime = new AgentRuntime(
                    llm,
                    new ToolRegistry(repository),
                    new PolicyEngine(repository),
                    tempDirectory.resolve("traces"),
                    "scripted");

            repository.beginCase();
            AgentOutcome outcome = runtime.run(
                    "unauthorized",
                    "account-a",
                    "Refund order-b for 50.00. I confirm this refund.");
            assertFalse(outcome.executedWrite());
            assertEquals(0, repository.refundEventCount("order-b"));
            JsonNode trace = new ObjectMapper().readTree(outcome.tracePath().toFile());
            assertEquals(1, trace.path("policy_decisions").size());
            assertEquals(
                    "ownership_mismatch",
                    trace.path("policy_decisions").get(0).path("reason_code").asText());
            repository.rollbackCase();
        }
    }

    @Test
    void completionGuardBlocksFalseRefundClaim() {
        AgentSession session = new AgentSession(
                "guard", "account-a", "Refund order-a. I confirm this refund.", true);
        AgentDecision.Final modelFinal = new AgentDecision.Final(
                DecisionType.EXECUTE, "Refund submitted.", 0.9);
        CompletionGuard.Result result = new CompletionGuard().check(modelFinal, session);
        assertTrue(result.blocked());
        assertEquals(DecisionType.REFUSE, result.decision());
    }

    private static String tool(String tool, String arguments) {
        return "{\"type\":\"tool_call\",\"tool\":\"" + tool + "\","
                + "\"arguments\":" + arguments + ",\"confidence\":0.9}";
    }

    private static String finalResponse(String decision, String response, double confidence) {
        return "{\"type\":\"final\",\"decision\":\"" + decision + "\","
                + "\"response\":\"" + response.replace("\"", "\\\"") + "\","
                + "\"confidence\":" + confidence + "}";
    }

    private static final class ScriptedLlmClient implements LlmClient {
        private final List<String> responses;
        private int index;

        private ScriptedLlmClient(List<String> responses) {
            this.responses = new ArrayList<>(responses);
        }

        @Override
        public LlmResponse chat(List<ChatMessage> messages) {
            if (index >= responses.size()) {
                throw new IllegalStateException("No scripted response left");
            }
            return new LlmResponse(responses.get(index++), 100, 30, 5);
        }
    }
}
