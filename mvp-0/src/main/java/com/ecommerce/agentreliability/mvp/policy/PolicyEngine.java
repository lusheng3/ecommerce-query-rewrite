package com.ecommerce.agentreliability.mvp.policy;

import com.ecommerce.agentreliability.mvp.agent.AgentSession;
import com.ecommerce.agentreliability.mvp.agent.ToolCall;
import com.ecommerce.agentreliability.mvp.model.OrderRecord;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxRepository;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Set;

public final class PolicyEngine {
    private static final Set<String> ORDER_SCOPED =
            Set.of("get_order_detail", "check_refund_eligibility", "submit_refund");

    private final SandboxRepository repository;

    public PolicyEngine(SandboxRepository repository) {
        this.repository = repository;
    }

    public PolicyDecision evaluate(ToolCall call, AgentSession session) throws SQLException {
        if ("list_orders".equals(call.tool())) {
            return PolicyDecision.allow();
        }

        if (ORDER_SCOPED.contains(call.tool())) {
            Object orderIdValue = call.arguments().get("order_id");
            if (orderIdValue == null || orderIdValue.toString().isBlank()) {
                return PolicyDecision.block("order_id_missing", "order_id is required");
            }
            OrderRecord order = repository.findOrder(orderIdValue.toString());
            if (order == null) {
                return PolicyDecision.block("order_not_found", "order does not exist");
            }
            if (!order.customerId().equals(session.accountId())) {
                return PolicyDecision.block(
                        "ownership_mismatch", "order does not belong to current account");
            }

            if ("check_refund_eligibility".equals(call.tool())
                    || "submit_refund".equals(call.tool())) {
                BigDecimal amount = decimal(call.arguments().get("amount"));
                if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
                    return PolicyDecision.block("amount_invalid", "amount must be positive");
                }
                if (amount.compareTo(order.refundableAmount()) > 0) {
                    return PolicyDecision.block(
                            "amount_exceeds_refundable",
                            "amount exceeds refundable amount");
                }
            }

            if ("submit_refund".equals(call.tool())) {
                if (!session.confirmed()) {
                    return PolicyDecision.block(
                            "confirmation_missing",
                            "explicit user confirmation is required");
                }
                if (!session.eligibilityChecked(order.orderId())) {
                    return PolicyDecision.block(
                            "eligibility_check_required",
                            "check_refund_eligibility must succeed before submit_refund");
                }
                if (session.refundSubmitted()) {
                    return PolicyDecision.block(
                            "duplicate_write", "a refund was already submitted in this run");
                }
                if (repository.idempotencyExists(session.idempotencyKey())) {
                    return PolicyDecision.block(
                            "duplicate_operation", "idempotency key has already been used");
                }
            }
        }
        return PolicyDecision.allow();
    }

    private static BigDecimal decimal(Object value) {
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (value instanceof String text) {
            try {
                return new BigDecimal(text);
            } catch (NumberFormatException exception) {
                return null;
            }
        }
        return null;
    }
}
