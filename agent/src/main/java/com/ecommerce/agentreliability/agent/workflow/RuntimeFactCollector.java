package com.ecommerce.agentreliability.agent.workflow;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubAction;
import com.ecommerce.agentreliability.agent.agent.RuntimeFacts;
import com.ecommerce.agentreliability.agent.model.DomainModels.OrderRecord;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class RuntimeFactCollector {
    private final SandboxRepository repository;

    public RuntimeFactCollector(SandboxRepository repository) {
        this.repository = repository;
    }

    public RuntimeFacts collect(String accountId, SubAction subAction)
            throws SQLException {
        List<OrderRecord> candidateOrders = repository.listOrders(accountId);
        List<String> candidateOrderIds = candidateOrders.stream()
                .map(OrderRecord::orderId)
                .toList();
        OrderRecord selectedOrder = subAction.orderIdHint() == null
                ? null
                : repository.findOrder(subAction.orderIdHint());
        Set<String> requiredFields = requiredFields(subAction);
        Set<String> missingFields = new LinkedHashSet<>(requiredFields);
        if (subAction.orderIdHint() != null) {
            missingFields.remove("order_id");
        }
        if (subAction.amountHint() != null) {
            missingFields.remove("amount");
        }
        if (subAction.parameters().containsKey("reason")) {
            missingFields.remove("reason");
        }
        if (subAction.parameters().containsKey("item_count")) {
            missingFields.remove("item_count");
        }
        boolean ambiguous = subAction.riskHints().contains("AMBIGUOUS_ORDER")
                || (subAction.orderIdHint() == null
                && candidateOrders.size() > 1
                && subAction.domain() != Domain.ORDER);
        return new RuntimeFacts(
                accountId,
                subAction.orderIdHint(),
                selectedOrder == null ? null : selectedOrder.customerId(),
                selectedOrder == null ? null : selectedOrder.status(),
                selectedOrder == null ? null : selectedOrder.refundableAmount(),
                subAction.amountHint(),
                candidateOrderIds,
                subAction.confirmationEvidence() != null
                        && !subAction.confirmationEvidence().isBlank(),
                requiredFields,
                missingFields,
                Set.of(),
                ambiguous);
    }

    private static Set<String> requiredFields(SubAction subAction) {
        if (subAction.action() == Action.QUERY
                && subAction.domain() == Domain.ORDER) {
            return Set.of();
        }
        if (subAction.domain() == Domain.REFUND) {
            return Set.of("order_id", "amount");
        }
        if (subAction.domain() == Domain.RETURN) {
            return Set.of("order_id", "reason", "item_count");
        }
        if (subAction.domain() == Domain.LOGISTICS) {
            return Set.of("order_id");
        }
        return Set.of();
    }
}
