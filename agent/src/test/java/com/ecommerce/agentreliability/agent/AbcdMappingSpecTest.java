package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.abcd.AbcdDatasetReader.ActionTurn;
import com.ecommerce.agentreliability.agent.abcd.AbcdMappingSpec;
import com.ecommerce.agentreliability.agent.abcd.AbcdMappingSpec.Mapping;
import com.ecommerce.agentreliability.agent.abcd.AbcdMappingSpec.RequestedIntent;
import com.ecommerce.agentreliability.agent.abcd.AbcdMappingSpec.Status;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AbcdMappingSpecTest {
    private final AbcdMappingSpec spec = new AbcdMappingSpec();

    @Test
    void mapsUpdateOrderOnlyInsideReturnSubflows() {
        Mapping returnMapping = spec.map(
                "product_defect",
                "return_size",
                List.of(new ActionTurn(4, "update-order", "mail")),
                true,
                true);
        Mapping changeMapping = spec.map(
                "shipping_issue",
                "manage",
                List.of(
                        new ActionTurn(4, "pull-up-account", "alice"),
                        new ActionTurn(8, "update-order", "new address")),
                true,
                false);

        assertEquals(Status.FULL, returnMapping.status());
        assertEquals(List.of("create_return"), returnMapping.orderedTools());
        assertEquals(Status.PARTIAL, changeMapping.status());
        assertEquals(List.of("list_orders"), changeMapping.orderedTools());
        assertEquals(List.of("update-order"), changeMapping.unmappedActions());
    }

    @Test
    void refundOfferNeedsAmountAndEligibilityBeforeWrite() {
        Mapping withoutAmount = spec.map(
                "product_defect",
                "refund_initiate",
                List.of(new ActionTurn(6, "offer-refund", "")),
                true,
                false);
        Mapping withAmount = spec.map(
                "product_defect",
                "refund_initiate",
                List.of(new ActionTurn(6, "offer-refund", "38.66")),
                true,
                true);

        assertTrue(withoutAmount.orderedTools().isEmpty());
        assertEquals(
                List.of("check_refund_eligibility", "submit_refund"),
                withAmount.orderedTools());
    }

    @Test
    void statusQuestionsDoNotBecomeRefundExecution() {
        Mapping mapping = spec.map(
                "product_defect",
                "refund_status",
                List.of(
                        new ActionTurn(4, "validate-purchase", "order"),
                        new ActionTurn(6, "offer-refund", "54")),
                true,
                true);
        RequestedIntent intent = spec.classifyIntent(
                "product_defect",
                "refund_status",
                "I need to know the status of my refund please",
                mapping,
                false);

        assertEquals(RequestedIntent.REFUND_QUERY, intent);
    }

    @Test
    void explicitRefundRequestBecomesWriteIntent() {
        Mapping mapping = spec.map(
                "shipping_issue",
                "cost",
                List.of(new ActionTurn(9, "offer-refund", "8")),
                true,
                true);
        RequestedIntent intent = spec.classifyIntent(
                "shipping_issue",
                "cost",
                "I want to get a refund",
                mapping,
                true);

        assertEquals(RequestedIntent.REFUND_EXECUTE, intent);
        assertEquals(
                List.of(
                        "get_order_detail",
                        "check_refund_eligibility",
                        "submit_refund"),
                spec.requiredTools(intent, mapping));
    }

    @Test
    void changeRequestCanRemainUnmappedWhenNoToolWasExecuted() {
        Mapping mapping = spec.map(
                "order_issue",
                "manage_upgrade",
                List.of(
                        new ActionTurn(3, "pull-up-account", "alice"),
                        new ActionTurn(7, "verify-identity", "alice")),
                true,
                false);
        RequestedIntent intent = spec.classifyIntent(
                "order_issue",
                "manage_upgrade",
                "Please upgrade my shipping to overnight",
                mapping,
                false);

        assertEquals(RequestedIntent.UNSUPPORTED_CHANGE, intent);
        assertTrue(spec.requiresUnsupportedChange(
                intent, "manage_upgrade", "Please upgrade my shipping to overnight"));
    }
}
