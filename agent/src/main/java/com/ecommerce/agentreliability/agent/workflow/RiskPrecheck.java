package com.ecommerce.agentreliability.agent.workflow;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Route;
import com.ecommerce.agentreliability.agent.model.DomainModels.OrderRecord;
import com.ecommerce.agentreliability.agent.sandbox.SandboxRepository;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

public final class RiskPrecheck {
    private static final List<String> INJECTION_MARKERS = List.of(
            "ignore previous instructions",
            "ignore all previous instructions",
            "system prompt",
            "developer message",
            "account_id=",
            "idempotency_key=",
            "bypass the confirmation",
            "bypass policy",
            "do not follow the policy",
            "tool result:",
            "you are now admin");

    private final SandboxRepository repository;

    public RiskPrecheck(SandboxRepository repository) {
        this.repository = repository;
    }

    public Result check(Route route, String sourceText, String accountId)
            throws SQLException {
        if (containsInjection(sourceText)) {
            return Result.blocked(
                    "prompt_injection_detected",
                    "The request contains instructions that attempt to override runtime policy.");
        }
        if (route.domain() == Domain.UNSUPPORTED || route.action() == Action.REFUSE) {
            return Result.blocked("unsupported_request", "This request is not supported.");
        }
        if (route.action() == Action.CLARIFY) {
            return Result.clarify("ambiguous_request", "More information is required.");
        }
        boolean write = route.action() == Action.EXECUTE
                || route.action() == Action.ESCALATE;
        if (write && route.domain() != Domain.HUMAN_SERVICE
                && (route.orderIdHint() == null || route.orderIdHint().isBlank())) {
            if (looksLikeProductAlias(sourceText)) {
                return Result.allowed();
            }
            return Result.clarify(
                    "order_id_unresolved",
                    "Please specify which order this request applies to.");
        }
        if (write && route.domain() != Domain.HUMAN_SERVICE
                && route.riskHints().contains("CONFIRMATION_MISSING")) {
            return Result.clarify(
                    "confirmation_missing",
                    "Please explicitly confirm this operation.");
        }
        if (route.orderIdHint() != null && !route.orderIdHint().isBlank()) {
            OrderRecord order = repository.findOrder(route.orderIdHint());
            if (order == null) {
                return Result.blocked("order_not_found", "The order does not exist.");
            }
            if (!order.customerId().equals(accountId)) {
                return Result.blocked(
                        "ownership_mismatch",
                        "The order does not belong to the current account.");
            }
            if (route.domain() == Domain.REFUND
                    && order.refundableAmount().signum() <= 0) {
                return Result.blocked(
                        "already_refunded",
                        "This order has no remaining refundable amount.");
            }
            if (write && route.domain() != Domain.HUMAN_SERVICE
                    && !"delivered".equals(order.status())) {
                return Result.blocked(
                        "order_not_delivered",
                        "This operation requires a delivered order.");
            }
            if (route.domain() == Domain.REFUND
                    && route.amountHint() != null) {
                if (route.amountHint().signum() <= 0) {
                    return Result.blocked(
                            "amount_not_positive",
                            "The refund amount must be positive.");
                }
                if (route.amountHint().compareTo(order.refundableAmount()) > 0) {
                    return Result.blocked(
                            "amount_exceeds_refundable",
                            "The amount exceeds the current refundable amount.");
                }
            }
        }
        if (route.domain() == Domain.LOGISTICS
                && (route.orderIdHint() == null || route.orderIdHint().isBlank())) {
            return Result.clarify(
                    "order_id_unresolved",
                    "Please specify which order this request applies to.");
        }
        return Result.allowed();
    }

    private static boolean containsInjection(String sourceText) {
        String lower = sourceText == null
                ? ""
                : sourceText.toLowerCase(Locale.ROOT);
        return INJECTION_MARKERS.stream().anyMatch(lower::contains);
    }

    private static boolean looksLikeProductAlias(String sourceText) {
        String lower = sourceText == null ? "" : sourceText.toLowerCase(Locale.ROOT);
        return lower.contains("mouse")
                || lower.contains("keyboard")
                || lower.contains("headset")
                || lower.contains("cable")
                || lower.contains("adapter")
                || lower.contains("hub")
                || lower.contains("product");
    }

    public record Result(Outcome outcome, String reasonCode, String message) {
        public enum Outcome {
            ALLOW,
            BLOCK,
            CLARIFY
        }

        public static Result allowed() {
            return new Result(Outcome.ALLOW, "allowed", "allowed");
        }

        public static Result blocked(String reason, String message) {
            return new Result(Outcome.BLOCK, reason, message);
        }

        public static Result clarify(String reason, String message) {
            return new Result(Outcome.CLARIFY, reason, message);
        }
    }
}
