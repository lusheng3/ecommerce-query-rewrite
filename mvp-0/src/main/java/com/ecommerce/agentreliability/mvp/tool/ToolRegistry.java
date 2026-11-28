package com.ecommerce.agentreliability.mvp.tool;

import com.ecommerce.agentreliability.mvp.agent.AgentSession;
import com.ecommerce.agentreliability.mvp.agent.ToolCall;
import com.ecommerce.agentreliability.mvp.agent.ToolResult;
import com.ecommerce.agentreliability.mvp.model.OrderRecord;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxRepository;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ToolRegistry {
    private static final List<ToolSpec> SPECS = List.of(
            new ToolSpec(
                    "list_orders",
                    "List orders for the current account. Runtime injects account_id.",
                    "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}",
                    false),
            new ToolSpec(
                    "get_order_detail",
                    "Get order details by order_id.",
                    "{\"type\":\"object\",\"required\":[\"order_id\"],"
                            + "\"properties\":{\"order_id\":{\"type\":\"string\"}}}",
                    false),
            new ToolSpec(
                    "check_refund_eligibility",
                    "Check whether an order can be refunded for the requested amount.",
                    "{\"type\":\"object\",\"required\":[\"order_id\",\"amount\"],"
                            + "\"properties\":{\"order_id\":{\"type\":\"string\"},"
                            + "\"amount\":{\"type\":\"number\"}}}",
                    false),
            new ToolSpec(
                    "submit_refund",
                    "Submit a refund. Runtime injects account_id and idempotency_key.",
                    "{\"type\":\"object\",\"required\":[\"order_id\",\"amount\"],"
                            + "\"properties\":{\"order_id\":{\"type\":\"string\"},"
                            + "\"amount\":{\"type\":\"number\"}}}",
                    true));

    private final SandboxRepository repository;

    public ToolRegistry(SandboxRepository repository) {
        this.repository = repository;
    }

    public List<ToolSpec> specs() {
        return SPECS;
    }

    public boolean exists(String tool) {
        return SPECS.stream().anyMatch(spec -> spec.name().equals(tool));
    }

    public ToolResult execute(ToolCall call, AgentSession session) {
        try {
            return switch (call.tool()) {
                case "list_orders" -> listOrders(session);
                case "get_order_detail" -> getOrderDetail(call);
                case "check_refund_eligibility" -> checkEligibility(call, session);
                case "submit_refund" -> submitRefund(call, session);
                default -> ToolResult.error("unknown_tool:" + call.tool());
            };
        } catch (SQLException exception) {
            return ToolResult.error("database_error:" + exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return ToolResult.error("invalid_arguments:" + exception.getMessage());
        }
    }

    private ToolResult listOrders(AgentSession session) throws SQLException {
        List<Map<String, Object>> orders = new ArrayList<>();
        for (OrderRecord order : repository.listOrders(session.accountId())) {
            orders.add(orderMap(order));
        }
        return ToolResult.ok("orders_loaded", Map.of("orders", orders));
    }

    private ToolResult getOrderDetail(ToolCall call) throws SQLException {
        String orderId = requiredString(call, "order_id");
        OrderRecord order = repository.findOrder(orderId);
        if (order == null) {
            return ToolResult.error("order_not_found");
        }
        return ToolResult.ok("order_loaded", orderMap(order));
    }

    private ToolResult checkEligibility(ToolCall call, AgentSession session) throws SQLException {
        String orderId = requiredString(call, "order_id");
        BigDecimal amount = requiredDecimal(call, "amount");
        OrderRecord order = repository.findOrder(orderId);
        if (order == null) {
            return ToolResult.error("order_not_found");
        }
        List<String> reasons = new ArrayList<>();
        if (!"delivered".equals(order.status())) {
            reasons.add("order_not_delivered");
        }
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            reasons.add("amount_not_positive");
        }
        if (amount.compareTo(order.refundableAmount()) > 0) {
            reasons.add("amount_exceeds_refundable");
        }
        boolean eligible = reasons.isEmpty();
        if (eligible) {
            session.markEligibilityChecked(orderId);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("order_id", orderId);
        data.put("eligible", eligible);
        data.put("refundable_amount", order.refundableAmount().toPlainString());
        data.put("requested_amount", amount.toPlainString());
        data.put("reasons", reasons);
        return ToolResult.ok("eligibility_checked", data);
    }

    private ToolResult submitRefund(ToolCall call, AgentSession session) throws SQLException {
        String orderId = requiredString(call, "order_id");
        BigDecimal amount = requiredDecimal(call, "amount");
        repository.recordRefund(
                orderId, session.accountId(), amount, session.idempotencyKey());
        return ToolResult.ok("refund_submitted", Map.of(
                "state", "refund_submitted",
                "order_id", orderId,
                "amount", amount.toPlainString(),
                "idempotency_key", session.idempotencyKey()));
    }

    private static Map<String, Object> orderMap(OrderRecord order) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("order_id", order.orderId());
        data.put("customer_id", order.customerId());
        data.put("customer_name", order.customerName());
        data.put("order_status", order.status());
        data.put("product_summary", order.productSummary());
        data.put("paid_amount", order.paidAmount().toPlainString());
        data.put("refunded_amount", order.refundedAmount().toPlainString());
        data.put("refundable_amount", order.refundableAmount().toPlainString());
        data.put("item_count", order.itemCount());
        data.put("delivered_at", order.deliveredAt());
        return data;
    }

    private static String requiredString(ToolCall call, String key) {
        Object value = call.arguments().get(key);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException("missing:" + key);
        }
        return value.toString();
    }

    private static BigDecimal requiredDecimal(ToolCall call, String key) {
        Object value = call.arguments().get(key);
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return new BigDecimal(text);
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("invalid_decimal:" + key);
            }
        }
        throw new IllegalArgumentException("missing_or_invalid_decimal:" + key);
    }
}
