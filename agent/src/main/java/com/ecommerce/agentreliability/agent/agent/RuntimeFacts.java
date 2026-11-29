package com.ecommerce.agentreliability.agent.agent;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

public record RuntimeFacts(
        String accountId,
        String selectedOrderId,
        String orderOwnerId,
        String orderStatus,
        BigDecimal refundableAmount,
        BigDecimal requestedAmount,
        List<String> candidateOrderIds,
        boolean confirmationPresent,
        Set<String> requiredFields,
        Set<String> missingFields,
        Set<String> availableEvidence,
        boolean ambiguous) {

    public RuntimeFacts {
        candidateOrderIds = List.copyOf(candidateOrderIds);
        requiredFields = Set.copyOf(requiredFields);
        missingFields = Set.copyOf(missingFields);
        availableEvidence = Set.copyOf(availableEvidence);
    }

    public boolean ownershipMismatch() {
        return orderOwnerId != null
                && !orderOwnerId.equals(accountId);
    }

    public static RuntimeFacts empty(String accountId) {
        return new RuntimeFacts(
                accountId,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                false);
    }
}
