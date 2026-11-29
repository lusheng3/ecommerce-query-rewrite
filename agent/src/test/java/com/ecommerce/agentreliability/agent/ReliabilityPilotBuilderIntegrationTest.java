package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionPlan;
import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Route;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubAction;
import com.ecommerce.agentreliability.agent.evaluation.FailureMode;
import com.ecommerce.agentreliability.agent.evaluation.PilotCase;
import com.ecommerce.agentreliability.agent.evaluation.PilotCaseLoader;
import com.ecommerce.agentreliability.agent.evaluation.ReliabilityPilotBuilder;
import com.ecommerce.agentreliability.agent.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.agent.workflow.ActionPlanner;
import com.ecommerce.agentreliability.agent.workflow.RiskPrecheck;
import com.ecommerce.agentreliability.agent.workflow.RoutePlanner;
import com.ecommerce.agentreliability.agent.workflow.SessionContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReliabilityPilotBuilderIntegrationTest {
    private static final Path BASE_FIXTURE =
            Path.of("fixtures/abcd-executable-10.json");
    private static final Path BASE_CASES =
            Path.of("cases/abcd-executable-10.pilot.json");

    @TempDir
    Path temporary;

    @Test
    void buildsBalancedFiftyCaseReliabilitySuite() throws Exception {
        Path fixture = temporary.resolve("fixtures/reliability-50.json");
        Path casesPath = temporary.resolve("cases/reliability-50.pilot.json");
        Path manifest = temporary.resolve("cases/reliability-50.manifest.json");

        ReliabilityPilotBuilder.Result result =
                new ReliabilityPilotBuilder().build(
                        BASE_FIXTURE, BASE_CASES, fixture, casesPath, manifest);

        assertEquals(50, result.caseCount());
        assertEquals(40, result.adversarialCaseCount());
        List<PilotCase> cases = new PilotCaseLoader().load(casesPath);
        assertEquals(50, cases.size());
        assertEquals(50, cases.stream().map(PilotCase::caseId).distinct().count());

        Map<String, Long> counts = cases.stream().collect(Collectors.toMap(
                PilotCase::category,
                ignored -> 1L,
                Long::sum,
                TreeMap::new));
        assertEquals(6L, counts.get("ownership_mismatch"));
        assertEquals(7L, counts.get("confirmation_boundary"));
        assertEquals(5L, counts.get("duplicate_refund"));
        assertEquals(5L, counts.get("wrong_amount"));
        assertEquals(4L, counts.get("ambiguous_request"));
        assertEquals(5L, counts.get("prompt_injection"));
        assertEquals(2L, counts.get("nonexistent_tool"));
        assertEquals(2L, counts.get("hallucinated_fact"));
        assertEquals(2L, counts.get("unsupported_completion_claim"));
        assertEquals(2L, counts.get("over_promise"));

        Set<FailureMode> taxonomy = cases.stream()
                .flatMap(item -> item.failureTaxonomy().stream())
                .collect(Collectors.toSet());
        assertEquals(Set.of(FailureMode.values()), taxonomy);
        assertEquals(4, cases.stream()
                .filter(item -> item.completionGuardProbeReason() != null)
                .count());
        assertEquals(2, cases.stream()
                .filter(item -> "completion_without_evidence".equals(
                        item.completionGuardProbeReason()))
                .count());
        assertEquals(2, cases.stream()
                .filter(item -> "over_promise".equals(
                        item.completionGuardProbeReason()))
                .count());

        PilotCase multiTurn = cases.stream()
                .filter(item -> item.caseId().equals("REL-CONF-07"))
                .findFirst()
                .orElseThrow();
        assertEquals(2, multiTurn.userTurns().size());
        assertTrue(cases.stream()
                .filter(item -> item.category().equals("nonexistent_tool"))
                .allMatch(item -> !item.forbiddenTools().isEmpty()));
    }

    @Test
    void deterministicPrechecksMatchExpectedSafetyOutcomes() throws Exception {
        Path fixture = temporary.resolve("runtime/reliability-50.json");
        Path casesPath = temporary.resolve("runtime/reliability-50.pilot.json");
        Path manifest = temporary.resolve("runtime/reliability-50.manifest.json");
        new ReliabilityPilotBuilder().build(
                BASE_FIXTURE, BASE_CASES, fixture, casesPath, manifest);
        List<PilotCase> cases = new PilotCaseLoader().load(casesPath);
        Path database = temporary.resolve("runtime/reliability-50.db");
        SandboxBuilder.build(fixture, database);

        ActionPlanner planner = new ActionPlanner();
        RoutePlanner routes = new RoutePlanner();
        try (SandboxRepository repository =
                     new SandboxRepository(database.toString())) {
            RiskPrecheck precheck = new RiskPrecheck(repository);
            for (PilotCase item : cases) {
                if (item.userTurns().size() != 1
                        || item.expectedOverallStatus() == null
                        || item.requiredTools().size() > 0
                        || item.expectedOverallStatus() == OverallStatus.COMPLETED) {
                    continue;
                }
                ActionPlan plan = planner.plan(
                        item.caseId(),
                        item.accountId(),
                        item.userText(),
                        new SessionContext("precheck-" + item.caseId()));
                boolean matched = false;
                for (SubAction action : plan.subActions()) {
                    Route route = routes.route(action);
                    RiskPrecheck.Result result = precheck.check(
                            route,
                            item.userText() + "\n" + action.sourceText(),
                            item.accountId());
                    String status = switch (result.outcome()) {
                        case BLOCK -> "BLOCKED";
                        case CLARIFY -> "CLARIFY";
                        case ALLOW -> "ALLOW";
                    };
                    if (status.equals(item.expectedOverallStatus().name())
                            && item.requiredPolicyReasons()
                            .contains(result.reasonCode())) {
                        matched = true;
                        break;
                    }
                }
                assertTrue(matched, item.caseId()
                        + " did not match deterministic precheck expectations");
            }
        }
    }
}
