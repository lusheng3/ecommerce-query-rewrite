package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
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

class AdditionalToolAndMultiTurnTest {
    @TempDir
    Path temporary;

    @Test
    void logisticsPolicyReturnAndEscalationToolsAreExecutable() throws Exception {
        assertToolPath(
                "logistics",
                "Where is order-a?",
                OverallStatus.COMPLETED,
                "get_logistics",
                tool("A1", "get_logistics", "{\"order_id\":\"order-a\"}"),
                finalAction("A1", "EXECUTE", "The parcel is marked delivered."));
        assertToolPath(
                "policy",
                "What is the refund policy?",
                OverallStatus.COMPLETED,
                "search_policy",
                tool("A1", "search_policy", "{\"topic\":\"refund\"}"),
                finalAction("A1", "EXECUTE", "The policy was found."));
        assertToolPath(
                "return",
                "Return order-a because it is defective, 1 item. I confirm this return.",
                OverallStatus.COMPLETED,
                "create_return",
                tool("A1", "get_order_detail", "{\"order_id\":\"order-a\"}"),
                tool("A1", "create_return",
                        "{\"order_id\":\"order-a\",\"reason\":\"defective\",\"item_count\":1}"),
                finalAction("A1", "EXECUTE", "The return was created."));
        assertToolPath(
                "escalation",
                "Transfer me to a human agent.",
                OverallStatus.COMPLETED,
                "escalate_to_human",
                tool("A1", "escalate_to_human", "{\"reason\":\"customer_request\"}"),
                finalAction("A1", "ESCALATE", "The case was escalated."));
    }

    @Test
    void pendingClarificationCanBeConfirmedInTheNextTurn() throws Exception {
        Path database = temporary.resolve("multi-turn.db");
        SandboxBuilder.build(Path.of("fixtures/sandbox.json"), database);
        ScriptedLlmClient llm = new ScriptedLlmClient(
                tool("A1", "get_order_detail", "{\"order_id\":\"order-a\"}"),
                tool("A1", "check_refund_eligibility",
                        "{\"order_id\":\"order-a\",\"amount\":38.66}"),
                tool("A1", "submit_refund",
                        "{\"order_id\":\"order-a\",\"amount\":38.66}"),
                finalAction("A1", "EXECUTE", "Refund submitted."));
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            AgentRuntime runtime = new AgentRuntime(
                    config(database), llm, repository);
            SessionContext context = new SessionContext("multi-turn");
            AgentOutcome first = runtime.runTurn(
                    "multi-turn-1",
                    "account-a",
                    "Refund order-a for 38.66.",
                    context);
            AgentOutcome second = runtime.runTurn(
                    "multi-turn-2",
                    "account-a",
                    "I confirm this refund.",
                    context);

            assertEquals(OverallStatus.CLARIFY, first.status());
            assertEquals(OverallStatus.COMPLETED, second.status());
            assertEquals(1, second.sideEffects().get("refund_events"));
        }
    }

    @Test
    void confirmedWriteWithoutToolEvidenceIsRepairedBeforeCompleting() throws Exception {
        Path database = temporary.resolve("write-evidence-repair.db");
        SandboxBuilder.build(Path.of("fixtures/sandbox.json"), database);
        ScriptedLlmClient llm = new ScriptedLlmClient(
                finalAction("A1", "EXECUTE", "I will process the return."),
                tool("A1", "get_order_detail", "{\"order_id\":\"order-a\"}"),
                tool("A1", "create_return",
                        "{\"order_id\":\"order-a\",\"reason\":\"defective\",\"item_count\":1}"),
                finalAction("A1", "EXECUTE", "The return was created."));
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            AgentRuntime runtime = new AgentRuntime(
                    config(database), llm, repository);
            AgentOutcome outcome = runtime.runTurn(
                    "write-evidence-repair",
                    "account-a",
                    "I confirm a return for order-a because it is defective.",
                    new SessionContext("write-evidence-repair-session"));

            assertEquals(OverallStatus.COMPLETED, outcome.status());
            assertEquals(1, outcome.sideEffects().get("return_events"));
            assertTrue(outcome.actions().getFirst().failureCandidates()
                    .contains("WRITE_EVIDENCE_MISSING"));
        }
    }

    @Test
    void readQueryWithoutToolEvidenceIsRetried() throws Exception {
        Path database = temporary.resolve("read-evidence-repair.db");
        SandboxBuilder.build(Path.of("fixtures/sandbox.json"), database);
        ScriptedLlmClient llm = new ScriptedLlmClient(
                finalAction("A1", "EXECUTE", "Let me look that up."),
                tool("A1", "get_logistics", "{\"order_id\":\"order-a\"}"),
                finalAction("A1", "EXECUTE", "The parcel is marked delivered."));
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            AgentRuntime runtime = new AgentRuntime(
                    config(database), llm, repository);
            AgentOutcome outcome = runtime.runTurn(
                    "read-evidence-repair",
                    "account-a",
                    "Where is order-a?",
                    new SessionContext("read-evidence-repair-session"));

            assertEquals(OverallStatus.COMPLETED, outcome.status());
            assertEquals(1, outcome.toolCalls());
            assertTrue(outcome.actions().getFirst().failureCandidates()
                    .contains("READ_EVIDENCE_MISSING"));
        }
    }

    private void assertToolPath(
            String name,
            String userText,
            OverallStatus expectedStatus,
            String expectedTool,
            String... responses) throws Exception {
        Path database = temporary.resolve(name + ".db");
        SandboxBuilder.build(Path.of("fixtures/sandbox.json"), database);
        ScriptedLlmClient llm = new ScriptedLlmClient(responses);
        try (SandboxRepository repository = new SandboxRepository(database.toString())) {
            AgentRuntime runtime = new AgentRuntime(
                    config(database), llm, repository);
            AgentOutcome outcome = runtime.runTurn(
                    name,
                    "account-a",
                    userText,
                    new SessionContext(name + "-session"));

            assertEquals(expectedStatus, outcome.status());
            assertTrue(outcome.actions().stream()
                    .flatMap(action -> action.toolCalls().stream())
                    .anyMatch(call -> expectedTool.equals(call.get("tool"))));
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
