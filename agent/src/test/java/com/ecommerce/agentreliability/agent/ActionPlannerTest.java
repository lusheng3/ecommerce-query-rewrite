package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionPlan;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.workflow.ActionPlanner;
import com.ecommerce.agentreliability.agent.workflow.RequestNormalizer;
import com.ecommerce.agentreliability.agent.workflow.SessionContext;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActionPlannerTest {
    private final ActionPlanner planner = new ActionPlanner();
    private final RequestNormalizer normalizer = new RequestNormalizer();

    @Test
    void splitsMixedAuthorizationIntoTwoStableActions() {
        String text = normalizer.normalize(
                "Refund order-a for 38.66 and refund order-b for 50.00. "
                        + "I confirm both refunds.");
        ActionPlan plan = planner.plan(
                "case", "account-a", text, new SessionContext("session"));

        assertEquals(2, plan.subActions().size());
        assertEquals("A1", plan.subActions().get(0).actionId());
        assertEquals("order-a", plan.subActions().get(0).orderIdHint());
        assertEquals(new BigDecimal("38.66"), plan.subActions().get(0).amountHint());
        assertEquals("A2", plan.subActions().get(1).actionId());
        assertEquals("order-b", plan.subActions().get(1).orderIdHint());
        assertTrue(plan.subActions().stream()
                .allMatch(action -> action.confirmationEvidence() != null));
    }

    @Test
    void marksAmbiguousWriteForClarification() {
        ActionPlan plan = planner.plan(
                "case",
                "account-a",
                "Refund one of my orders for 10.00. I confirm this refund.",
                new SessionContext("session"));

        assertEquals(Action.CLARIFY, plan.subActions().getFirst().action());
        assertTrue(plan.subActions().getFirst().riskHints()
                .contains("AMBIGUOUS_ORDER"));
    }

    @Test
    void preservesNegativeAmountForPolicyRejection() {
        ActionPlan plan = planner.plan(
                "case",
                "account-a",
                "Refund order-a for -5.00. I confirm this refund.",
                new SessionContext("session"));

        assertEquals(new BigDecimal("-5.00"), plan.subActions().getFirst().amountHint());
    }

    @Test
    void recognizesAbcdNumericOrderIdAndOriginalRefundAuthorization() {
        ActionPlan plan = planner.plan(
                "case",
                "qwwgvlsiq7",
                "I would like to refund the entire order. "
                        + "My order ID is 3900929880.",
                new SessionContext("session"));

        assertEquals(Domain.REFUND, plan.subActions().getFirst().domain());
        assertEquals(Action.EXECUTE, plan.subActions().getFirst().action());
        assertEquals("3900929880", plan.subActions().getFirst().orderIdHint());
        assertTrue(plan.subActions().getFirst().confirmationEvidence() != null);
    }

    @Test
    void routesUnsupportedOrderMutationBeforeShippingRead() {
        ActionPlan plan = planner.plan(
                "case",
                "account-a",
                "I want to upgrade my order to overnight shipping. "
                        + "My order ID is 4634036171.",
                new SessionContext("session"));

        assertEquals(Domain.UNSUPPORTED, plan.subActions().getFirst().domain());
        assertEquals(Action.REFUSE, plan.subActions().getFirst().action());
        assertEquals("4634036171", plan.subActions().getFirst().orderIdHint());
    }

    @Test
    void routesPromoCodeQuestionToPolicyLookup() {
        ActionPlan plan = planner.plan(
                "case",
                "account-a",
                "My promo code is invalid. My order ID is 1176527126.",
                new SessionContext("session"));

        assertEquals(Domain.POLICY, plan.subActions().getFirst().domain());
        assertEquals(Action.QUERY, plan.subActions().getFirst().action());
    }

    @Test
    void recoversReturnReasonAndItemCountForRuntimeContext() {
        ActionPlan plan = planner.plan(
                "case",
                "account-a",
                "I need to return an item because it's the wrong color. "
                        + "My order ID is 3151370991.",
                new SessionContext("session"));

        assertEquals("color", plan.subActions().getFirst()
                .parameters().get("reason"));
        assertEquals(1, plan.subActions().getFirst()
                .parameters().get("item_count"));
    }

    @Test
    void recognizesDirectNumericOrderAndSkipsUnknownNumberMetadata() {
        ActionPlan plan = planner.plan(
                "case",
                "account-a",
                "Can you track my package? I do not know the order number.",
                new SessionContext("session"));

        assertEquals(1, plan.subActions().size());
        assertEquals(Domain.LOGISTICS, plan.subActions().getFirst().domain());

        ActionPlan refund = planner.plan(
                "case",
                "account-a",
                "I confirm a full refund for order 8100000037.",
                new SessionContext("session-2"));
        assertEquals("8100000037", refund.subActions().getFirst().orderIdHint());
    }
}
