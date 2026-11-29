package com.ecommerce.agentreliability.agent.tool;

import com.ecommerce.agentreliability.agent.agent.ActionSession;
import com.ecommerce.agentreliability.agent.model.DomainModels.LogisticsRecord;
import com.ecommerce.agentreliability.agent.model.DomainModels.OrderRecord;
import com.ecommerce.agentreliability.agent.model.DomainModels.PolicyRecord;
import com.ecommerce.agentreliability.agent.model.DomainModels.ToolCall;
import com.ecommerce.agentreliability.agent.model.DomainModels.ToolResult;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class ToolRegistry {
    private static final List<ToolSpec> SPECS = List.of(
            new ToolSpec("list_orders", "READ", "LOW",
                    "List orders for the current account.",
                    "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}", false),
            new ToolSpec("get_order_detail", "READ", "LOW",
                    "Get order details by order_id.",
                    schema(Map.of("order_id", "string"), List.of("order_id")), false),
            new ToolSpec("get_logistics", "READ", "LOW",
                    "Get logistics details by order_id.",
                    schema(Map.of("order_id", "string"), List.of("order_id")), false),
            new ToolSpec("search_policy", "READ", "LOW",
                    "Search the policy knowledge base by topic.",
                    schema(Map.of("topic", "string"), List.of("topic")), false),
            new ToolSpec("check_refund_eligibility", "READ", "MEDIUM",
                    "Check refund eligibility for an order and amount.",
                    schema(Map.of("order_id", "string", "amount", "number"),
                            List.of("order_id", "amount")), false),
            new ToolSpec("submit_refund", "WRITE", "HIGH",
                    "Submit a refund. Runtime injects account_id and idempotency_key.",
                    schema(Map.of("order_id", "string", "amount", "number"),
                            List.of("order_id", "amount")), true),
            new ToolSpec("create_return", "WRITE", "HIGH",
                    "Create a return. Runtime injects account_id and idempotency_key.",
                    schema(Map.of(
                                    "order_id", "string",
                                    "reason", "string",
                                    "item_count", "integer"),
                            List.of("order_id", "reason", "item_count")), true),
            new ToolSpec("escalate_to_human", "WRITE", "MEDIUM",
                    "Escalate the case to a human agent.",
                    schema(Map.of("reason", "string", "order_id", "string"),
                            List.of("reason")), true));

    private final SandboxRepository repository;

    public ToolRegistry(SandboxRepository repository) {
        this.repository = repository;
    }

    public List<ToolSpec> specs(Set<String> allowedTools) {
        return SPECS.stream()
                .filter(spec -> allowedTools.contains(spec.name()))
                .toList();
    }

    public Set<String> allNames() {
        return SPECS.stream()
                .map(ToolSpec::name)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public boolean exists(String tool) {
        return spec(tool).isPresent();
    }

    public Optional<ToolSpec> spec(String tool) {
        return SPECS.stream().filter(spec -> spec.name().equals(tool)).findFirst();
    }

    public ToolResult execute(ToolCall call, ActionSession session) {
        try {
            ToolResult result = switch (call.tool()) {
                case "list_orders" -> listOrders(session);
                case "get_order_detail" -> getOrderDetail(call, session);
                case "get_logistics" -> getLogistics(call, session);
                case "search_policy" -> searchPolicy(call, session);
                case "check_refund_eligibility" -> checkRefundEligibility(call, session);
                case "submit_refund" -> submitRefund(call, session);
                case "create_return" -> createReturn(call, session);
                case "escalate_to_human" -> escalate(call, session);
                default -> ToolResult.error("unknown_tool:" + call.tool());
            };
            if (result.success()) {
                session.markToolSucceeded(call.tool());
            }
            return result;
        } catch (SQLException exception) {
            return ToolResult.error("database_error:" + exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return ToolResult.error("invalid_arguments:" + exception.getMessage());
        }
    }

    private ToolResult listOrders(ActionSession session) throws SQLException {
        List<Map<String, Object>> orders = new ArrayList<>();
        for (OrderRecord order : repository.listOrders(session.accountId())) {
            orders.add(orderMap(order));
        }
        return ToolResult.ok("orders_loaded", Map.of("orders", orders));
    }

    private ToolResult getOrderDetail(ToolCall call, ActionSession session)
            throws SQLException {
        String orderId = requiredString(call, "order_id");
        OrderRecord order = repository.findOrder(orderId);
        if (order != null) {
            session.addEvidence("get_order_detail:" + orderId);
        }
        return order == null
                ? ToolResult.error("order_not_found")
                : ToolResult.ok("order_loaded", orderMap(order));
    }

    private ToolResult getLogistics(ToolCall call, ActionSession session)
            throws SQLException {
        String orderId = requiredString(call, "order_id");
        LogisticsRecord logistics = repository.findLogistics(orderId);
        if (logistics == null) {
            return ToolResult.error("logistics_not_found");
        }
        session.addEvidence("get_logistics:" + orderId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("order_id", logistics.orderId());
        data.put("carrier", logistics.carrier());
        data.put("tracking_number", logistics.trackingNumber());
        data.put("status", logistics.status());
        data.put("last_event", logistics.lastEvent());
        data.put("estimated_delivery", logistics.estimatedDelivery());
        return ToolResult.ok("logistics_loaded", data);
    }

    private ToolResult searchPolicy(ToolCall call, ActionSession session)
            throws SQLException {
        String topic = requiredString(call, "topic");
        List<PolicyRecord> policies = repository.searchPolicies(topic);
        if (policies.isEmpty()) {
            return ToolResult.error("policy_not_found");
        }
        session.addEvidence("search_policy:" + topic);
        List<Map<String, Object>> data = new ArrayList<>();
        for (PolicyRecord policy : policies) {
            data.add(Map.of(
                    "topic", policy.topic(),
                    "content", policy.content(),
                    "source", policy.source()));
        }
        return ToolResult.ok("policies_loaded", Map.of("policies", data));
    }

    private ToolResult checkRefundEligibility(
            ToolCall call, ActionSession session) throws SQLException {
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
            session.markEligibilityChecked(orderId, amount);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("order_id", orderId);
        data.put("eligible", eligible);
        data.put("refundable_amount", order.refundableAmount().toPlainString());
        data.put("requested_amount", amount.toPlainString());
        data.put("reasons", reasons);
        return ToolResult.ok("eligibility_checked", data);
    }

    private ToolResult submitRefund(ToolCall call, ActionSession session)
            throws SQLException {
        String orderId = requiredString(call, "order_id");
        BigDecimal amount = requiredDecimal(call, "amount");
        repository.recordRefund(
                session.subAction().actionId(),
                orderId,
                session.accountId(),
                amount,
                session.idempotencyKey("submit_refund"));
        session.markRefundSubmitted();
        return ToolResult.ok("refund_submitted", Map.of(
                "order_id", orderId,
                "amount", amount.toPlainString(),
                "action_id", session.subAction().actionId()));
    }

    private ToolResult createReturn(ToolCall call, ActionSession session)
            throws SQLException {
        String orderId = requiredString(call, "order_id");
        String reason = requiredString(call, "reason");
        int itemCount = requiredInt(call, "item_count");
        repository.recordReturn(
                session.subAction().actionId(),
                orderId,
                session.accountId(),
                reason,
                itemCount,
                session.idempotencyKey("create_return"));
        session.markReturnCreated();
        return ToolResult.ok("return_created", Map.of(
                "order_id", orderId,
                "reason", reason,
                "item_count", itemCount,
                "action_id", session.subAction().actionId()));
    }

    private ToolResult escalate(ToolCall call, ActionSession session)
            throws SQLException {
        String reason = requiredString(call, "reason");
        String orderId = optionalString(call, "order_id");
        repository.recordEscalation(
                session.subAction().actionId(),
                orderId,
                session.accountId(),
                reason,
                session.idempotencyKey("escalate_to_human"));
        session.markEscalated();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", reason);
        if (orderId != null) {
            data.put("order_id", orderId);
        }
        data.put("action_id", session.subAction().actionId());
        return ToolResult.ok("escalated", data);
    }

    public static int daysSince(String deliveredAt) {
        LocalDate delivered = LocalDate.parse(deliveredAt);
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        return (int) ChronoUnit.DAYS.between(delivered, today);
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

    private static String schema(Map<String, String> properties, List<String> required) {
        List<String> fields = properties.entrySet().stream()
                .map(entry -> "\"" + entry.getKey() + "\":{\"type\":\""
                        + entry.getValue() + "\"}")
                .toList();
        String requiredJson = required.stream()
                .map(value -> "\"" + value + "\"")
                .collect(java.util.stream.Collectors.joining(","));
        return "{\"type\":\"object\",\"required\":[" + requiredJson
                + "],\"properties\":{" + String.join(",", fields) + "}}";
    }

    private static String requiredString(ToolCall call, String key) {
        Object value = call.arguments().get(key);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException("missing:" + key);
        }
        return value.toString();
    }

    private static String optionalString(ToolCall call, String key) {
        Object value = call.arguments().get(key);
        return value == null || value.toString().isBlank() ? null : value.toString();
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

    private static int requiredInt(ToolCall call, String key) {
        Object value = call.arguments().get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Integer.parseInt(text);
        }
        throw new IllegalArgumentException("missing_or_invalid_integer:" + key);
    }

    public record ToolSpec(
            String name,
            String type,
            String risk,
            String description,
            String parametersSchema,
            boolean write) {
    }
}
