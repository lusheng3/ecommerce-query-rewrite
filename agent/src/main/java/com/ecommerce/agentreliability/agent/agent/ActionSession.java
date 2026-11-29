package com.ecommerce.agentreliability.agent.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Route;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubAction;
import com.ecommerce.agentreliability.agent.model.DomainModels.ToolCall;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class ActionSession {
    private final String requestId;
    private final String accountId;
    private final SubAction subAction;
    private final Route route;
    private final Set<String> allowedTools;
    private RuntimeFacts runtimeFacts;
    private final Set<String> evidence = new LinkedHashSet<>();
    private final List<String> successfulTools = new ArrayList<>();
    private final List<DecisionType> decisionObservations = new ArrayList<>();
    private String verifiedOrderId;
    private java.math.BigDecimal verifiedRefundAmount;
    private boolean eligibilityChecked;
    private boolean refundSubmitted;
    private boolean returnCreated;
    private boolean escalated;

    public ActionSession(
            String requestId,
            String accountId,
            SubAction subAction,
            Route route,
            Set<String> allowedTools) {
        this(
                requestId,
                accountId,
                subAction,
                route,
                allowedTools,
                RuntimeFacts.empty(accountId));
    }

    public ActionSession(
            String requestId,
            String accountId,
            SubAction subAction,
            Route route,
            Set<String> allowedTools,
            RuntimeFacts runtimeFacts) {
        this.requestId = requestId;
        this.accountId = accountId;
        this.subAction = subAction;
        this.route = route;
        this.allowedTools = Set.copyOf(allowedTools);
        this.runtimeFacts = runtimeFacts;
    }

    public String requestId() {
        return requestId;
    }

    public String accountId() {
        return accountId;
    }

    public SubAction subAction() {
        return subAction;
    }

    public Route route() {
        return route;
    }

    public Set<String> allowedTools() {
        return allowedTools;
    }

    public RuntimeFacts runtimeFacts() {
        return runtimeFacts;
    }

    public boolean confirmed() {
        return subAction.confirmationEvidence() != null
                && !subAction.confirmationEvidence().isBlank();
    }

    public String idempotencyKey(String operation) {
        return UUID.nameUUIDFromBytes(
                (requestId + ":" + subAction.actionId() + ":" + operation)
                        .getBytes(StandardCharsets.UTF_8))
                .toString();
    }

    public void markEligibilityChecked(String orderId, java.math.BigDecimal amount) {
        eligibilityChecked = true;
        verifiedOrderId = orderId;
        verifiedRefundAmount = amount;
        evidence.add("check_refund_eligibility:" + orderId + ":"
                + amount.toPlainString());
    }

    public boolean eligibilityChecked() {
        return eligibilityChecked;
    }

    public boolean eligibilityMatches(String orderId, java.math.BigDecimal amount) {
        return eligibilityChecked
                && verifiedOrderId != null
                && verifiedOrderId.equals(orderId)
                && verifiedRefundAmount != null
                && verifiedRefundAmount.compareTo(amount) == 0;
    }

    public void markToolSucceeded(String tool) {
        successfulTools.add(tool);
        evidence.add(tool);
    }

    public void resolveObservedFields(ToolCall call) {
        Set<String> missing = new LinkedHashSet<>(runtimeFacts.missingFields());
        String orderId = text(call.arguments().get("order_id"));
        if (orderId != null) {
            missing.remove("order_id");
        }
        BigDecimal amount = decimal(call.arguments().get("amount"));
        if (amount != null) {
            missing.remove("amount");
        }
        if (text(call.arguments().get("reason")) != null) {
            missing.remove("reason");
        }
        if (call.arguments().get("item_count") instanceof Number number
                && number.intValue() > 0) {
            missing.remove("item_count");
        }
        Set<String> availableEvidence = new LinkedHashSet<>(
                runtimeFacts.availableEvidence());
        availableEvidence.addAll(evidence);
        runtimeFacts = new RuntimeFacts(
                runtimeFacts.accountId(),
                orderId == null ? runtimeFacts.selectedOrderId() : orderId,
                runtimeFacts.orderOwnerId(),
                runtimeFacts.orderStatus(),
                runtimeFacts.refundableAmount(),
                amount == null ? runtimeFacts.requestedAmount() : amount,
                runtimeFacts.candidateOrderIds(),
                runtimeFacts.confirmationPresent(),
                runtimeFacts.requiredFields(),
                missing,
                availableEvidence,
                runtimeFacts.ambiguous());
    }

    public List<String> successfulTools() {
        return List.copyOf(successfulTools);
    }

    public boolean toolSucceeded(String tool) {
        return successfulTools.contains(tool);
    }

    public void markRefundSubmitted() {
        refundSubmitted = true;
        evidence.add("submit_refund");
    }

    public boolean refundSubmitted() {
        return refundSubmitted;
    }

    public void markReturnCreated() {
        returnCreated = true;
        evidence.add("create_return");
    }

    public boolean returnCreated() {
        return returnCreated;
    }

    public void markEscalated() {
        escalated = true;
        evidence.add("escalate_to_human");
    }

    public boolean escalated() {
        return escalated;
    }

    public void addEvidence(String value) {
        evidence.add(value);
    }

    public Set<String> evidence() {
        return Set.copyOf(evidence);
    }

    public void recordDecisionObservation(DecisionType decision) {
        decisionObservations.add(decision);
    }

    public List<DecisionType> decisionObservations() {
        return List.copyOf(decisionObservations);
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank()
                ? null
                : value.toString();
    }

    private static BigDecimal decimal(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return new BigDecimal(text);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
