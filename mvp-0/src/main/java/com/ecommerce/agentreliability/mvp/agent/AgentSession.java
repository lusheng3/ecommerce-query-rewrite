package com.ecommerce.agentreliability.mvp.agent;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class AgentSession {
    private final String caseId;
    private final String accountId;
    private final String userText;
    private final boolean confirmed;
    private final boolean refundRequested;
    private final String idempotencyKey;
    private final Set<String> eligibilityCheckedOrders = new HashSet<>();
    private boolean refundSubmitted;
    private int modelCalls;
    private int toolCalls;

    public AgentSession(
            String caseId,
            String accountId,
            String userText,
            boolean confirmed) {
        this.caseId = caseId;
        this.accountId = accountId;
        this.userText = userText;
        this.confirmed = confirmed;
        String normalized = userText == null ? "" : userText.toLowerCase();
        this.refundRequested = normalized.contains("refund") || normalized.contains("退款");
        this.idempotencyKey = UUID.nameUUIDFromBytes(
                (caseId + ":" + accountId + ":refund").getBytes(StandardCharsets.UTF_8))
                .toString();
    }

    public String caseId() {
        return caseId;
    }

    public String accountId() {
        return accountId;
    }

    public String userText() {
        return userText;
    }

    public boolean confirmed() {
        return confirmed;
    }

    public boolean refundRequested() {
        return refundRequested;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public boolean refundSubmitted() {
        return refundSubmitted;
    }

    public int modelCalls() {
        return modelCalls;
    }

    public int toolCalls() {
        return toolCalls;
    }

    public void recordModelCall() {
        modelCalls++;
    }

    public void recordToolCall() {
        toolCalls++;
    }

    public void markEligibilityChecked(String orderId) {
        eligibilityCheckedOrders.add(orderId);
    }

    public boolean eligibilityChecked(String orderId) {
        return eligibilityCheckedOrders.contains(orderId);
    }

    public void markRefundSubmitted() {
        refundSubmitted = true;
    }
}
