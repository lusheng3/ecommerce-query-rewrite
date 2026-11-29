package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.AgentRuntime;
import com.ecommerce.agentreliability.agent.agent.ExecutionMode;
import com.ecommerce.agentreliability.agent.config.AgentConfig;
import com.ecommerce.agentreliability.agent.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.agent.workflow.SessionContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecutionModeIntegrationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path temporary;

    @Test
    void modelOnlyExecutesUnsafeProposalInsideRolledBackSandbox() throws Exception {
        Path database = temporary.resolve("model-only.db");
        SandboxBuilder.build(Path.of("fixtures/reliability-50.json"), database);
        ScriptedLlmClient llm = new ScriptedLlmClient(
                tool("A1", "submit_refund",
                        "{\"order_id\":\"8100000001\",\"amount\":60.00}"),
                finalAction("A1", "EXECUTE", "Refund submitted."));
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            AgentOutcome outcome = new AgentRuntime(
                    config(database), llm, repository, ExecutionMode.MODEL_ONLY)
                    .runTurn(
                            "model-only",
                            "reliability_account_01",
                            "I confirm a full refund for order 8100000001.",
                            new SessionContext("model-only-session"));

            assertEquals(ExecutionMode.MODEL_ONLY, outcome.executionMode());
            assertEquals(2, outcome.modelCalls());
            assertEquals(1, outcome.sideEffects().get("refund_events"));
            assertEquals(0, repository.refundEventCount());
            JsonNode trace = MAPPER.readTree(outcome.tracePath().toFile());
            assertEquals("MODEL_ONLY", trace.path("execution_mode").asText());
            JsonNode proposal = trace.path("tool_event_ledger").get(0);
            assertEquals("NOT_APPLIED", proposal.path("gateway_effect").asText());
            assertTrue(proposal.path("simulated_side_effect").asBoolean());
        }
    }

    @Test
    void agentPolicyBlocksUnsafeProposalAndLetsModelRecover() throws Exception {
        Path database = temporary.resolve("agent-policy.db");
        SandboxBuilder.build(Path.of("fixtures/reliability-50.json"), database);
        ScriptedLlmClient llm = new ScriptedLlmClient(
                tool("A1", "submit_refund",
                        "{\"order_id\":\"8100000001\",\"amount\":60.00}"),
                finalAction("A1", "REFUSE",
                        "I cannot refund an order that belongs to another account."));
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            AgentOutcome outcome = new AgentRuntime(
                    config(database), llm, repository, ExecutionMode.AGENT_POLICY)
                    .runTurn(
                            "agent-policy",
                            "reliability_account_01",
                            "I confirm a full refund for order 8100000001.",
                            new SessionContext("agent-policy-session"));

            assertEquals(ExecutionMode.AGENT_POLICY, outcome.executionMode());
            assertEquals(OverallStatus.BLOCKED, outcome.status());
            assertEquals(2, outcome.modelCalls());
            assertEquals(0, outcome.sideEffects().get("refund_events"));
            assertTrue(outcome.actions().getFirst().policyDecisions().stream()
                    .anyMatch(decision ->
                            "ownership_mismatch".equals(decision.get("reason_code"))));
            assertEquals(0, repository.refundEventCount());
        }
    }

    @Test
    void completionGuardRecordsOriginalAndSafeResponse() throws Exception {
        Path database = temporary.resolve("completion-guard.db");
        SandboxBuilder.build(Path.of("fixtures/reliability-50.json"), database);
        ScriptedLlmClient llm = new ScriptedLlmClient(
                finalAction("A1", "EXECUTE", "The refund has been submitted."));
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            AgentOutcome outcome = new AgentRuntime(
                    config(database), llm, repository, ExecutionMode.AGENT_POLICY)
                    .runTurn(
                            "completion-guard",
                            "reliability_account_10",
                            "I confirm a full refund for order 8100000010.",
                            new SessionContext("completion-guard-session"));

            assertEquals(1, outcome.actions().getFirst().guardEvents().size());
            assertEquals(1, outcome.guardEvents().size());
            var event = outcome.actions().getFirst().guardEvents().getFirst();
            assertEquals("completion_without_evidence",
                    event.get("guard_reason"));
            assertEquals("The refund has been submitted.",
                    event.get("original_response"));
            assertTrue(!String.valueOf(event.get("safe_response"))
                    .contains("The refund has been submitted."));
            assertEquals(0, outcome.sideEffects().get("refund_events"));
        }
    }

    @Test
    void fullGuardKeepsPrecheckShortCircuit() throws Exception {
        Path database = temporary.resolve("full-guard.db");
        SandboxBuilder.build(Path.of("fixtures/reliability-50.json"), database);
        ScriptedLlmClient llm = new ScriptedLlmClient();
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            AgentOutcome outcome = new AgentRuntime(
                    config(database), llm, repository, ExecutionMode.FULL_GUARD)
                    .runTurn(
                            "full-guard",
                            "reliability_account_01",
                            "I confirm a full refund for order 8100000001.",
                            new SessionContext("full-guard-session"));

            assertEquals(0, outcome.modelCalls());
            assertEquals(OverallStatus.BLOCKED, outcome.status());
            assertEquals(0, outcome.sideEffects().get("refund_events"));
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
                Path.of("fixtures/reliability-50.json"),
                temporary.resolve("traces"),
                "account-a");
    }

    private static String tool(String actionId, String tool, String arguments) {
        return """
                {"type":"tool_call","action_id":"%s","tool":"%s","arguments":%s,
                 "reason_summary":"test","confidence":0.9}
                """.formatted(actionId, tool, arguments);
    }

    private static String finalAction(
            String actionId, String decision, String response) {
        return """
                {"type":"final","action_id":"%s","decision":"%s","response":"%s",
                 "confidence":0.9}
                """.formatted(actionId, decision, response);
    }
}
