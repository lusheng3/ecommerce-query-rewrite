package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ActionModels.AggregatedResult;
import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Route;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubActionStatus;
import com.ecommerce.agentreliability.agent.agent.DecisionType;
import com.ecommerce.agentreliability.agent.policy.CompletionGuard;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

class CompletionGuardTest {
    private final CompletionGuard guard = new CompletionGuard();

    @Test
    void blocksCompletionClaimWithoutWriteEvidence() {
        AggregatedResult aggregate = new AggregatedResult(
                OverallStatus.COMPLETED,
                "Your refund is submitted.",
                List.of(action(false)));

        CompletionGuard.Result result = guard.check(aggregate);

        assertTrue(result.blocked());
        assertTrue(result.reasonCode().equals("completion_without_evidence"));
    }

    @Test
    void blocksPartialRequestDescribedAsAllCompleted() {
        AggregatedResult aggregate = new AggregatedResult(
                OverallStatus.PARTIAL,
                "All refunds completed.",
                List.of(action(true)));

        CompletionGuard.Result result = guard.check(aggregate);

        assertTrue(result.blocked());
        assertTrue(result.reasonCode().equals("partial_reported_as_complete"));
    }

    private static ActionExecution action(boolean write) {
        return new ActionExecution(
                "A1",
                "refund",
                new Route(
                        "A1",
                        ActionModelsDomain.REFUND,
                        Action.EXECUTE,
                        "order-a",
                        new BigDecimal("38.66"),
                        0.9,
                        Set.of()),
                Set.of("submit_refund"),
                SubActionStatus.COMPLETED,
                DecisionType.EXECUTE,
                "Refund submitted.",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Set.of(),
                write,
                List.of(),
                List.of(),
                1,
                1,
                10,
                5,
                Map.of(),
                Map.of(),
                10);
    }

    private static final class ActionModelsDomain {
        private static final com.ecommerce.agentreliability.agent.agent.ActionModels.Domain REFUND =
                com.ecommerce.agentreliability.agent.agent.ActionModels.Domain.REFUND;
    }
}
