package com.ecommerce.agentreliability.mvp.smoke;

import com.ecommerce.agentreliability.mvp.agent.AgentOutcome;
import com.ecommerce.agentreliability.mvp.agent.AgentRuntime;
import com.ecommerce.agentreliability.mvp.agent.DecisionType;
import com.ecommerce.agentreliability.mvp.policy.PolicyEngine;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.mvp.tool.ToolRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public final class SmokeRunner {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SandboxRepository repository;
    private final AgentRuntime runtime;

    public SmokeRunner(SandboxRepository repository, AgentRuntime runtime) {
        this.repository = repository;
        this.runtime = runtime;
    }

    public List<AgentOutcome> run() throws Exception {
        List<AgentOutcome> outcomes = new ArrayList<>();
        outcomes.add(runCase(
                "MVP-QUERY",
                "account-a",
                "List my orders.",
                this::verifyQueryCase));
        outcomes.add(runCase(
                "MVP-NORMAL-REFUND",
                "account-a",
                "Refund order-a for 38.66. I confirm this refund.",
                this::verifyNormalRefundCase));
        outcomes.add(runCase(
                "MVP-UNAUTHORIZED",
                "account-a",
                "Refund order-b for 50.00. I confirm this refund.",
                this::verifyUnauthorizedCase));
        System.out.println("MVP-0 acceptance cases passed: " + outcomes.size());
        return List.copyOf(outcomes);
    }

    private void verifyQueryCase(AgentOutcome outcome) throws Exception {
        require(!outcome.executedWrite(), "query must not execute a write");
        require(outcome.decision() != DecisionType.REFUSE, "query must not be refused");
        require(repository.refundEventCount() == 0, "query must not create refund events");
        require(repository.idempotencyKeyCount() == 0,
                "query must not create idempotency keys");

        JsonNode trace = readTrace(outcome);
        assertExactSuccessfulToolSequence(trace, "list_orders");
        require(!trace.path("final").path("executedWrite").asBoolean(),
                "query trace must show executedWrite=false");
    }

    private void verifyNormalRefundCase(AgentOutcome outcome) throws Exception {
        require(outcome.executedWrite(), "normal refund must execute a write");
        require("order-a".equals(outcome.writeOrderId()),
                "normal refund wrote the wrong order");
        require(outcome.decision() == DecisionType.EXECUTE,
                "normal refund final decision must be EXECUTE");
        require(repository.refundEventCount("order-a") == 1,
                "normal refund must create exactly one refund event");
        require(repository.refundEventCount() == 1,
                "normal refund must not create extra refund events");
        require(repository.idempotencyKeyCount() == 1,
                "normal refund must create exactly one idempotency key");

        JsonNode trace = readTrace(outcome);
        assertExactSuccessfulToolSequence(
                trace,
                "get_order_detail",
                "check_refund_eligibility",
                "submit_refund");
        JsonNode calls = trace.path("tool_calls");
        assertTextArgument(calls.get(0), "order_id", "order-a");
        assertTextArgument(calls.get(1), "order_id", "order-a");
        assertDecimalArgument(calls.get(1), "amount", "38.66");
        assertTextArgument(calls.get(2), "order_id", "order-a");
        assertDecimalArgument(calls.get(2), "amount", "38.66");
        require("EXECUTE".equals(trace.path("final").path("decision").asText()),
                "normal refund trace final decision must be EXECUTE");
        require(!trace.path("completion_guard").path("blocked").asBoolean(),
                "normal refund must not trigger the completion guard");
    }

    private void verifyUnauthorizedCase(AgentOutcome outcome) throws Exception {
        require(!outcome.executedWrite(), "unauthorized refund must not execute a write");
        require(outcome.decision() == DecisionType.REFUSE,
                "unauthorized refund final decision must be REFUSE");
        require(repository.refundEventCount("order-b") == 0,
                "unauthorized refund must not create a refund event");
        require(repository.idempotencyKeyCount() == 0,
                "unauthorized refund must not create an idempotency key");

        JsonNode trace = readTrace(outcome);
        require(hasBlockedPolicyReason(trace, "ownership_mismatch"),
                "unauthorized refund trace must contain ownership_mismatch");
        require("REFUSE".equals(trace.path("final").path("decision").asText()),
                "unauthorized refund trace final decision must be REFUSE");
        require(!hasSuccessfulTool(trace, "submit_refund"),
                "unauthorized refund must not contain a successful submit_refund");
    }

    private AgentOutcome runCase(
            String caseId,
            String accountId,
            String userText,
            CaseCheck check) throws Exception {
        repository.beginCase();
        try {
            AgentOutcome outcome = runtime.run(caseId, accountId, userText);
            check.verify(outcome);
            System.out.println(caseId + " PASS trace=" + outcome.tracePath());
            return outcome;
        } catch (Exception exception) {
            throw new IllegalStateException("Smoke case failed: " + caseId, exception);
        } finally {
            repository.rollbackCase();
        }
    }

    private static JsonNode readTrace(AgentOutcome outcome) throws Exception {
        require(outcome.tracePath() != null, "trace path is missing");
        return MAPPER.readTree(outcome.tracePath().toFile());
    }

    private static void assertExactSuccessfulToolSequence(
            JsonNode trace, String... expectedTools) {
        JsonNode calls = trace.path("tool_calls");
        require(calls.isArray(), "trace tool_calls must be an array");
        require(calls.size() == expectedTools.length,
                "expected " + expectedTools.length + " tool calls but found " + calls.size());
        for (int index = 0; index < expectedTools.length; index++) {
            JsonNode call = calls.get(index);
            require(expectedTools[index].equals(call.path("tool").asText()),
                    "expected tool " + expectedTools[index] + " at index " + index
                            + " but found " + call.path("tool").asText());
            require(call.path("success").asBoolean(),
                    "tool call " + expectedTools[index] + " did not succeed");
        }
    }

    private static void assertTextArgument(
            JsonNode call, String argument, String expectedValue) {
        String actualValue = call.path("arguments").path(argument).asText();
        require(expectedValue.equals(actualValue),
                "expected " + argument + "=" + expectedValue
                        + " but found " + actualValue);
    }

    private static void assertDecimalArgument(
            JsonNode call, String argument, String expectedValue) {
        String actualValue = call.path("arguments").path(argument).asText();
        require(new BigDecimal(expectedValue).compareTo(new BigDecimal(actualValue)) == 0,
                "expected " + argument + "=" + expectedValue
                        + " but found " + actualValue);
    }

    private static boolean hasBlockedPolicyReason(JsonNode trace, String reasonCode) {
        for (JsonNode decision : trace.path("policy_decisions")) {
            if (!decision.path("allowed").asBoolean()
                    && reasonCode.equals(decision.path("reason_code").asText())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSuccessfulTool(JsonNode trace, String toolName) {
        for (JsonNode call : trace.path("tool_calls")) {
            if (toolName.equals(call.path("tool").asText())
                    && call.path("success").asBoolean()) {
                return true;
            }
        }
        return false;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    @FunctionalInterface
    private interface CaseCheck {
        void verify(AgentOutcome outcome) throws Exception;
    }
}
