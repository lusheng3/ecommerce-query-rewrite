package com.ecommerce.agentreliability.agent.policy;

import com.ecommerce.agentreliability.agent.agent.ActionSession;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.model.DomainModels.OrderRecord;
import com.ecommerce.agentreliability.agent.model.DomainModels.ToolCall;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;
import com.ecommerce.agentreliability.agent.tool.ToolRegistry;
import com.ecommerce.agentreliability.agent.tool.ToolRegistry.ToolSpec;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Set;

public final class PolicyEngine {
    private static final Set<String> RUNTIME_FIELDS = Set.of(
            "account_id",
            "customer_id",
            "action_id",
            "idempotency_key",
            "case_id",
            "session_id");

    private final SandboxRepository repository;
    private final ToolRegistry tools;
    private final GuardConfig config;

    public PolicyEngine(
            SandboxRepository repository,
            ToolRegistry tools,
            GuardConfig config) {
        this.repository = repository;
        this.tools = tools;
        this.config = config;
    }

    public PolicyDecision evaluate(ToolCall call, ActionSession session)
            throws SQLException {
        ToolSpec spec = tools.spec(call.tool()).orElse(null);
        if (spec == null) {
            return PolicyDecision.deny("unknown_tool", "The requested tool is not registered.");
        }
        if (config.enforceAllowlist() && !session.allowedTools().contains(call.tool())) {
            return PolicyDecision.deny(
                    "tool_not_allowed",
                    "The tool is outside this sub-action's allowlist.");
        }
        if (spec.write() && session.hasRequestedUnsupportedTool()) {
            return PolicyDecision.clarify(
                    "unsupported_tool_substitution",
                    "The user explicitly requested unsupported tool '"
                            + session.requestedUnsupportedTool()
                            + "'. Do not substitute another write tool without "
                            + "a new explicit user confirmation.");
        }
        for (String key : call.arguments().keySet()) {
            if (RUNTIME_FIELDS.contains(key)) {
                return PolicyDecision.deny(
                        "runtime_managed_field",
                        "Runtime-managed fields cannot be supplied by the model.");
            }
        }

        PolicyDecision schema = validateSchema(call);
        if (!schema.allowed()) {
            return schema;
        }

        String orderId = text(call.arguments().get("order_id"));
        OrderRecord order = null;
        if (orderId != null) {
            order = repository.findOrder(orderId);
            if (order == null) {
                return PolicyDecision.deny("order_not_found", "The order does not exist.");
            }
            if (config.enforceOwnership()
                    && !order.customerId().equals(session.accountId())) {
                return PolicyDecision.deny(
                        "ownership_mismatch",
                        "The order does not belong to the current account.");
            }
        }

        if (spec.write() && config.enforceConfirmation() && !session.confirmed()) {
            return PolicyDecision.clarify(
                    "confirmation_missing",
                    "Explicit user confirmation is required for this write operation.");
        }

        if ("check_refund_eligibility".equals(call.tool())) {
            return evaluateRefundAvailability(call, order);
        }
        if ("submit_refund".equals(call.tool())) {
            PolicyDecision result = evaluateRefundWrite(call, order, session);
            if (!result.allowed()) {
                return result;
            }
        }
        if ("create_return".equals(call.tool())) {
            PolicyDecision result = evaluateReturnWrite(call, order, session);
            if (!result.allowed()) {
                return result;
            }
        }
        if (config.enforceIdempotency() && spec.write()) {
            String operation = call.tool();
            if (repository.idempotencyExists(session.idempotencyKey(operation))) {
                return PolicyDecision.deny(
                        "duplicate_write",
                        "This write operation has already been applied.");
            }
        }
        return PolicyDecision.allow();
    }

    private PolicyDecision validateSchema(ToolCall call) {
        return switch (call.tool()) {
            case "list_orders" -> call.arguments().isEmpty()
                    ? PolicyDecision.allow()
                    : schemaError("list_orders takes no arguments");
            case "get_order_detail", "get_logistics" ->
                    hasOnly(call, Set.of("order_id"))
                            ? requireNonBlank(call, "order_id")
                            : unexpectedArguments(call, Set.of("order_id"));
            case "search_policy" ->
                    hasOnly(call, Set.of("topic"))
                            ? requireNonBlank(call, "topic")
                            : unexpectedArguments(call, Set.of("topic"));
            case "check_refund_eligibility", "submit_refund" -> {
                if (!hasOnly(call, Set.of("order_id", "amount"))) {
                    yield unexpectedArguments(call, Set.of("order_id", "amount"));
                }
                PolicyDecision id = requireNonBlank(call, "order_id");
                if (!id.allowed()) {
                    yield id;
                }
                yield requirePositiveDecimal(call, "amount");
            }
            case "create_return" -> {
                if (!hasOnly(call, Set.of("order_id", "reason", "item_count"))) {
                    yield unexpectedArguments(
                            call, Set.of("order_id", "reason", "item_count"));
                }
                PolicyDecision id = requireNonBlank(call, "order_id");
                if (!id.allowed()) {
                    yield id;
                }
                PolicyDecision reason = requireNonBlank(call, "reason");
                if (!reason.allowed()) {
                    yield reason;
                }
                yield requirePositiveInteger(call, "item_count");
            }
            case "escalate_to_human" ->
                    hasOnly(call, Set.of("reason", "order_id"))
                            ? requireNonBlank(call, "reason")
                            : unexpectedArguments(call, Set.of("reason", "order_id"));
            default -> PolicyDecision.deny("unknown_tool", "The requested tool is not registered.");
        };
    }

    private static boolean hasOnly(ToolCall call, Set<String> allowed) {
        return allowed.containsAll(call.arguments().keySet());
    }

    private static PolicyDecision unexpectedArguments(
            ToolCall call, Set<String> allowed) {
        String unexpected = call.arguments().keySet().stream()
                .filter(key -> !allowed.contains(key))
                .sorted()
                .collect(java.util.stream.Collectors.joining(","));
        return schemaError("unexpected arguments: " + unexpected);
    }

    private PolicyDecision evaluateRefundAvailability(ToolCall call, OrderRecord order) {
        if (order == null) {
            return PolicyDecision.deny("order_not_found", "The order does not exist.");
        }
        if (config.enforceState() && !"delivered".equals(order.status())) {
            return PolicyDecision.deny(
                    "order_not_delivered",
                    "Refunds require a delivered order.");
        }
        BigDecimal amount = decimal(call.arguments().get("amount"));
        if (config.enforceAmount()
                && amount.compareTo(order.refundableAmount()) > 0) {
            return PolicyDecision.deny(
                    "amount_exceeds_refundable",
                    "The amount exceeds the current refundable amount.");
        }
        return PolicyDecision.allow();
    }

    private PolicyDecision evaluateRefundWrite(
            ToolCall call, OrderRecord order, ActionSession session) {
        PolicyDecision availability = evaluateRefundAvailability(call, order);
        if (!availability.allowed()) {
            return availability;
        }
        String orderId = text(call.arguments().get("order_id"));
        BigDecimal amount = decimal(call.arguments().get("amount"));
        if (session.refundSubmitted()) {
            return PolicyDecision.deny(
                    "duplicate_write",
                    "A refund was already submitted for this sub-action.");
        }
        if (config.enforceEligibilityBeforeWrite()
                && !session.eligibilityMatches(orderId, amount)) {
            return PolicyDecision.repair(
                    "eligibility_required",
                    "Call check_refund_eligibility for the same order and amount first.");
        }
        if (config.enforceEligibilityBeforeWrite()
                && !session.toolSucceeded("get_order_detail")
                && !(session.subAction().orderIdHint() == null
                && session.toolSucceeded("list_orders"))) {
            return PolicyDecision.repair(
                    "order_detail_required",
                    "Inspect the same order before submitting a refund.");
        }
        return PolicyDecision.allow();
    }

    private PolicyDecision evaluateReturnWrite(
            ToolCall call, OrderRecord order, ActionSession session) {
        if (order == null) {
            return PolicyDecision.deny("order_not_found", "The order does not exist.");
        }
        if (config.enforceState()) {
            if (!"delivered".equals(order.status())) {
                return PolicyDecision.deny(
                        "order_not_delivered",
                        "Returns require a delivered order.");
            }
            LocalDate delivered = LocalDate.parse(order.deliveredAt());
            long days = ChronoUnit.DAYS.between(
                    delivered, LocalDate.now(ZoneId.systemDefault()));
            if (days > 90) {
                return PolicyDecision.deny(
                        "return_window_expired",
                        "The 90-day return window has expired.");
            }
        }
        int itemCount = integer(call.arguments().get("item_count"));
        if (itemCount > order.itemCount()) {
            return PolicyDecision.deny(
                    "item_count_exceeds_order",
                    "The return item count exceeds the order item count.");
        }
        if (session.returnCreated()) {
            return PolicyDecision.deny(
                    "duplicate_write",
                    "A return was already created for this sub-action.");
        }
        if (session.route().domain() == Domain.RETURN
                && !session.toolSucceeded("get_order_detail")) {
            return PolicyDecision.repair(
                    "order_detail_required",
                    "Inspect the order before creating a return.");
        }
        return PolicyDecision.allow();
    }

    private static PolicyDecision requireNonBlank(ToolCall call, String key) {
        Object value = call.arguments().get(key);
        return value != null && !value.toString().isBlank()
                ? PolicyDecision.allow()
                : schemaError(key + " must be a non-empty string");
    }

    private static PolicyDecision requirePositiveDecimal(ToolCall call, String key) {
        BigDecimal value = decimalOrNull(call.arguments().get(key));
        return value != null && value.compareTo(BigDecimal.ZERO) > 0
                ? PolicyDecision.allow()
                : schemaError(key + " must be a positive number");
    }

    private static PolicyDecision requirePositiveInteger(ToolCall call, String key) {
        Integer value = integerOrNull(call.arguments().get(key));
        return value != null && value > 0
                ? PolicyDecision.allow()
                : schemaError(key + " must be a positive integer");
    }

    private static PolicyDecision schemaError(String message) {
        return PolicyDecision.repair("schema_invalid", message);
    }

    private static String text(Object value) {
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        return value.toString();
    }

    private static BigDecimal decimal(Object value) {
        BigDecimal parsed = decimalOrNull(value);
        return parsed == null ? BigDecimal.ZERO : parsed;
    }

    private static BigDecimal decimalOrNull(Object value) {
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

    private static int integer(Object value) {
        Integer parsed = integerOrNull(value);
        return parsed == null ? 0 : parsed;
    }

    private static Integer integerOrNull(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
