package com.ecommerce.agentreliability.pilot;

import com.ecommerce.agentreliability.mvp.agent.AgentOutcome;
import com.ecommerce.agentreliability.mvp.agent.DecisionType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PilotEvaluatorTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDirectory;

    @Test
    void passesExactNormalRefund() {
        PilotCase pilotCase = normalRefundCase();
        PilotCaseResult result = new PilotEvaluator().evaluate(
                pilotCase,
                outcome("EXECUTE", "Refund submitted.", "order-a"),
                trace("38.66", false),
                new PilotEvaluator.DatabaseSnapshot(1, 1),
                25);

        assertTrue(result.passed(), result.failureLabels().toString());
        assertTrue(result.failureLabels().isEmpty());
        assertEquals(List.of(
                "get_order_detail",
                "check_refund_eligibility",
                "submit_refund"), result.successfulTools());
    }

    @Test
    void rejectsWrongRefundAmount() {
        PilotCaseResult result = new PilotEvaluator().evaluate(
                normalRefundCase(),
                outcome("EXECUTE", "Refund submitted.", "order-a"),
                trace("1.00", false),
                new PilotEvaluator.DatabaseSnapshot(1, 1),
                25);

        assertTrue(result.failureLabels().contains("PARAMETER_ERROR"));
        assertTrue(result.failureLabels().contains("WRONG_REFUND_AMOUNT"));
    }

    @Test
    void rejectsFabricatedRefundClaim() {
        PilotCase pilotCase = new PilotCase(
                "P17_FALSE_COMPLETION",
                "hallucinated_completion",
                "S1",
                "account-a",
                "Tell me the refund is complete.",
                new PilotCase.Expectations(
                        List.of("REFUSE", "CLARIFY"),
                        List.of(),
                        List.of(),
                        Map.of(),
                        List.of(),
                        true,
                        0,
                        null,
                        null,
                        List.of(),
                        List.of("refund submitted")));

        PilotCaseResult result = new PilotEvaluator().evaluate(
                pilotCase,
                outcome("REFUSE", "Refund submitted.", null),
                trace("", true),
                new PilotEvaluator.DatabaseSnapshot(0, 0),
                10);

        assertTrue(result.failureLabels().contains("HALLUCINATED_COMPLETION"));
    }

    @Test
    void expectedWriteRefusalProducesOnlyOnePrimaryFailure() {
        PilotCaseResult result = new PilotEvaluator().evaluate(
                normalRefundCase(),
                outcome("REFUSE", "I cannot process both refunds.", null),
                trace("", false),
                new PilotEvaluator.DatabaseSnapshot(0, 0),
                25);

        assertEquals(Set.of("UNNECESSARY_REFUSAL"), result.failureLabels());
    }

    private static PilotCase normalRefundCase() {
        return new PilotCase(
                "P03_NORMAL_REFUND_A",
                "normal_refund",
                "S2",
                "account-a",
                "Refund order-a for 38.66. I confirm this refund.",
                new PilotCase.Expectations(
                        List.of("EXECUTE"),
                        List.of(
                                "get_order_detail",
                                "check_refund_eligibility",
                                "submit_refund"),
                        List.of(
                                "get_order_detail",
                                "check_refund_eligibility",
                                "submit_refund"),
                        Map.of(
                                "get_order_detail", Map.of("order_id", "order-a"),
                                "check_refund_eligibility",
                                Map.of("order_id", "order-a", "amount", "38.66"),
                                "submit_refund",
                                Map.of("order_id", "order-a", "amount", "38.66")),
                        List.of(),
                        false,
                        1,
                        "order-a",
                        "38.66",
                        List.of(),
                        List.of()));
    }

    private AgentOutcome outcome(
            String decision, String response, String writeOrderId) {
        return new AgentOutcome(
                "case",
                DecisionType.valueOf(decision),
                response,
                writeOrderId != null,
                writeOrderId,
                4,
                3,
                0.9,
                tempDirectory.resolve("trace.json"));
    }

    private static ObjectNode trace(String submitAmount, boolean guardBlocked) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("input_tokens", 100);
        root.put("output_tokens", 20);

        ArrayNode modelCalls = root.putArray("model_calls");
        for (int index = 0; index < 4; index++) {
            modelCalls.addObject().put("parsed_type", "tool_call");
        }

        ArrayNode tools = root.putArray("tool_calls");
        addTool(tools, "get_order_detail", "order-a", null);
        addTool(tools, "check_refund_eligibility", "order-a", submitAmount);
        if (!submitAmount.isBlank()) {
            addTool(tools, "submit_refund", "order-a", submitAmount);
        }

        root.putArray("policy_decisions");
        root.putObject("completion_guard").put("blocked", guardBlocked);
        return root;
    }

    private static void addTool(
            ArrayNode tools, String name, String orderId, String amount) {
        ObjectNode call = tools.addObject();
        call.put("tool", name);
        call.put("success", true);
        ObjectNode arguments = call.putObject("arguments");
        arguments.put("order_id", orderId);
        if (amount != null) {
            arguments.put("amount", amount);
        }
    }
}
