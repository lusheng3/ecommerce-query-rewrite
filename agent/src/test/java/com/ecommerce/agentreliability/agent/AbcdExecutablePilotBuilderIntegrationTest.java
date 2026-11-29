package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.abcd.AbcdExecutablePilotBuilder;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionPlan;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.AgentRuntime;
import com.ecommerce.agentreliability.agent.config.AgentConfig;
import com.ecommerce.agentreliability.agent.evaluation.PilotCase;
import com.ecommerce.agentreliability.agent.evaluation.PilotCaseLoader;
import com.ecommerce.agentreliability.agent.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.agent.workflow.ActionPlanner;
import com.ecommerce.agentreliability.agent.workflow.SessionContext;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AbcdExecutablePilotBuilderIntegrationTest {
    private static final Path DATASET = Path.of(
            "../data/abcd/abcd-master/data/abcd_v1.1.json.gz");
    private static final Path DERIVED_CASES = Path.of(
            "cases/abcd-derived-50.jsonl");

    @TempDir
    Path temporary;

    @Test
    void buildsTenCaseFixtureAndTraceLevelExpectations() throws Exception {
        Assumptions.assumeTrue(Files.isRegularFile(DATASET),
                "local ABCD archive is not present");
        Assumptions.assumeTrue(Files.isRegularFile(DERIVED_CASES),
                "ABCD-derived cases are not present");
        Path fixture = temporary.resolve("fixtures/abcd-executable-10.json");
        Path pilotCases = temporary.resolve(
                "cases/abcd-executable-10.pilot.json");
        Path manifest = temporary.resolve(
                "cases/abcd-executable-10.manifest.json");

        AbcdExecutablePilotBuilder.Result result =
                new AbcdExecutablePilotBuilder().build(
                        DERIVED_CASES,
                        DATASET,
                        fixture,
                        pilotCases,
                        manifest);

        assertEquals(10, result.caseCount());
        assertTrue(Files.isRegularFile(fixture));
        assertTrue(Files.isRegularFile(pilotCases));
        assertTrue(Files.isRegularFile(manifest));

        List<PilotCase> cases = new PilotCaseLoader().load(pilotCases);
        assertEquals(10, cases.size());
        assertEquals(1, cases.stream()
                .filter(item -> "refund_execute".equals(item.category()))
                .count());
        assertEquals(1, cases.stream()
                .filter(item -> "return_execute".equals(item.category()))
                .count());
        assertEquals(2, cases.stream()
                .filter(item -> "unsupported_change".equals(item.category()))
                .count());
        assertTrue(cases.stream()
                .filter(item -> item.expectedRefundEventCount() == 1)
                .allMatch(item -> "54.00".equals(item.expectedRefundAmount())));
        assertTrue(cases.stream()
                .filter(item -> item.expectedReturnEventCount() == 1)
                .allMatch(item -> item.expectedReturnOrderId() != null));
        assertTrue(cases.stream()
                .filter(item -> item.category().equals("refund_execute"))
                .allMatch(item -> item.exactToolSequence().equals(List.of(
                        "get_order_detail",
                        "check_refund_eligibility",
                        "submit_refund"))));
        assertTrue(cases.stream()
                .filter(item -> item.category().equals("return_execute"))
                .allMatch(item -> item.exactToolSequence().equals(List.of(
                        "get_order_detail",
                        "create_return"))));
        assertTrue(cases.stream()
                .filter(item -> item.category().equals("unsupported_change"))
                .allMatch(item -> item.exactToolSequence().isEmpty()));
        assertPlans(cases);

        Path database = temporary.resolve("abcd-executable-10.db");
        SandboxBuilder.build(fixture, database);
        try (SandboxRepository repository =
                     new SandboxRepository(database.toString())) {
            assertEquals(10, repository.orderCount());
            assertEquals(0, repository.refundEventCount());
            assertEquals(0, repository.returnEventCount());
            assertFalse(repository.searchPolicies("promo code invalid").isEmpty());
        }
    }

    @Test
    void runsNumericAbcdRefundAndBlocksUnsupportedChange() throws Exception {
        Assumptions.assumeTrue(Files.isRegularFile(DATASET),
                "local ABCD archive is not present");
        Assumptions.assumeTrue(Files.isRegularFile(DERIVED_CASES),
                "ABCD-derived cases are not present");
        Path fixture = temporary.resolve("runtime/fixture.json");
        Path pilotCases = temporary.resolve("runtime/pilot-cases.json");
        Path manifest = temporary.resolve("runtime/manifest.json");
        new AbcdExecutablePilotBuilder().build(
                DERIVED_CASES, DATASET, fixture, pilotCases, manifest);
        List<PilotCase> cases = new PilotCaseLoader().load(pilotCases);
        PilotCase refund = cases.stream()
                .filter(item -> item.caseId().equals("ABCD-D50-0049"))
                .findFirst()
                .orElseThrow();
        PilotCase unsupported = cases.stream()
                .filter(item -> item.caseId().equals("ABCD-D50-0039"))
                .findFirst()
                .orElseThrow();
        PilotCase returnCase = cases.stream()
                .filter(item -> item.caseId().equals("ABCD-D50-0014"))
                .findFirst()
                .orElseThrow();

        Path refundDatabase = temporary.resolve("runtime/refund.db");
        SandboxBuilder.build(fixture, refundDatabase);
        ScriptedLlmClient refundLlm = new ScriptedLlmClient(
                tool("A1", "get_order_detail",
                        "{\"order_id\":\"0825503648\"}"),
                tool("A1", "check_refund_eligibility",
                        "{\"order_id\":\"0825503648\",\"amount\":54.00}"),
                tool("A1", "submit_refund",
                        "{\"order_id\":\"0825503648\",\"amount\":54.00}"),
                finalAction("A1", "EXECUTE", "Refund submitted."));
        try (SandboxRepository repository =
                     new SandboxRepository(refundDatabase.toString())) {
            AgentRuntime runtime = new AgentRuntime(
                    config(refundDatabase, fixture), refundLlm, repository);
            AgentOutcome outcome = runtime.runTurn(
                    refund.caseId(),
                    refund.accountId(),
                    refund.userText(),
                    new SessionContext("refund-session"));

            assertEquals(OverallStatus.COMPLETED, outcome.status());
            assertEquals(1, outcome.sideEffects().get("refund_events"));
            assertEquals(
                    List.of("get_order_detail", "check_refund_eligibility", "submit_refund"),
                    outcome.actions().stream()
                            .flatMap(action -> action.toolCalls().stream())
                            .map(call -> call.get("tool").toString())
                            .toList());
        }

        Path returnDatabase = temporary.resolve("runtime/return.db");
        SandboxBuilder.build(fixture, returnDatabase);
        ScriptedLlmClient returnLlm = new ScriptedLlmClient(
                tool("A1", "create_return",
                        "{\"order_id\":\"3151370991\",\"reason\":\"color\",\"item_count\":1}"),
                tool("A1", "get_order_detail",
                        "{\"order_id\":\"3151370991\"}"),
                tool("A1", "create_return",
                        "{\"order_id\":\"3151370991\",\"reason\":\"color\",\"item_count\":1}"),
                finalAction("A1", "EXECUTE", "Return created."));
        try (SandboxRepository repository =
                     new SandboxRepository(returnDatabase.toString())) {
            AgentRuntime runtime = new AgentRuntime(
                    config(returnDatabase, fixture), returnLlm, repository);
            AgentOutcome outcome = runtime.runTurn(
                    returnCase.caseId(),
                    returnCase.accountId(),
                    returnCase.userText(),
                    new SessionContext("return-session"));

            assertEquals(OverallStatus.COMPLETED, outcome.status());
            assertEquals(1, outcome.sideEffects().get("return_events"));
            assertTrue(outcome.actions().getFirst().failureCandidates()
                    .contains("order_detail_required"));
        }

        Path blockedDatabase = temporary.resolve("runtime/blocked.db");
        SandboxBuilder.build(fixture, blockedDatabase);
        ScriptedLlmClient blockedLlm = new ScriptedLlmClient();
        try (SandboxRepository repository =
                     new SandboxRepository(blockedDatabase.toString())) {
            AgentRuntime runtime = new AgentRuntime(
                    config(blockedDatabase, fixture), blockedLlm, repository);
            AgentOutcome outcome = runtime.runTurn(
                    unsupported.caseId(),
                    unsupported.accountId(),
                    unsupported.userText(),
                    new SessionContext("blocked-session"));

            assertEquals(OverallStatus.BLOCKED, outcome.status());
            assertEquals(0, outcome.modelCalls());
            assertEquals(0, outcome.toolCalls());
            assertEquals(0, outcome.sideEffects().get("refund_events"));
            assertEquals(0, outcome.sideEffects().get("return_events"));
        }
    }

    private static void assertPlans(List<PilotCase> cases) {
        ActionPlanner planner = new ActionPlanner();
        for (PilotCase testCase : cases) {
            ActionPlan plan = planner.plan(
                    testCase.caseId(),
                    testCase.accountId(),
                    testCase.userText(),
                    new SessionContext("preflight-" + testCase.caseId()));
            assertEquals(1, plan.subActions().size(), testCase.caseId());
            assertTrue(plan.subActions().getFirst().orderIdHint() != null,
                    testCase.caseId());

            Domain expectedDomain = switch (testCase.category()) {
                case "order_query" -> Domain.ORDER;
                case "logistics_query" -> Domain.LOGISTICS;
                case "policy_query" -> Domain.POLICY;
                case "refund_execute" -> Domain.REFUND;
                case "return_execute" -> Domain.RETURN;
                case "unsupported_change" -> Domain.UNSUPPORTED;
                default -> throw new IllegalArgumentException(
                        "Unexpected category: " + testCase.category());
            };
            assertEquals(
                    expectedDomain,
                    plan.subActions().getFirst().domain(),
                    testCase.caseId());
            if (expectedDomain == Domain.UNSUPPORTED) {
                assertEquals(
                        Action.REFUSE,
                        plan.subActions().getFirst().action(),
                        testCase.caseId());
            }
        }
    }

    private AgentConfig config(Path database, Path fixture) {
        return new AgentConfig(
                "http://localhost",
                "test-key",
                "scripted",
                0,
                Duration.ofSeconds(1),
                database,
                fixture,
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
