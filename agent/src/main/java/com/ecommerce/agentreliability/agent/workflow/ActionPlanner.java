package com.ecommerce.agentreliability.agent.workflow;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionPlan;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubAction;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ActionPlanner {
    private static final Pattern ORDER_ID = Pattern.compile(
            "(?i)(?:\\border-([a-zA-Z0-9_-]+)\\b"
                    + "|\\border(?:\\s+id)?\\s*(?:is|:|=)\\s*(\\d{6,})\\b"
                    + "|\\borders?\\s*(?::|is|=)?\\s*(\\d{6,})\\b)");
    private static final Pattern AMOUNT = Pattern.compile(
            "(?i)(?:for|amount(?: of)?|refund(?: of)?|\\$)\\s*\\$?\\s*"
                    + "(-?\\d{1,6}(?:\\.\\d{1,2})?)");
    private static final Pattern CLAUSE_BOUNDARY = Pattern.compile(
            "(?i)(?:\\s+and\\s+(?=refund|return|show|list|track|check|tell|transfer|escalate)"
                    + "|\\s+then\\s+|(?<=[.!?])\\s+|;|\\n)");

    public ActionPlan plan(
            String requestId,
            String accountId,
            String normalizedText,
            SessionContext context) {
        if (UserConfirmation.isConfirmationOnly(normalizedText)
                && context.pendingPlan() != null) {
            return confirmPending(requestId, normalizedText, context.pendingPlan());
        }

        String confirmationEvidence = UserConfirmation.find(normalizedText).orElse(null);
        List<String> globalOrderIds = orderIds(normalizedText);
        String fallbackOrderId = globalOrderIds.size() == 1
                ? globalOrderIds.getFirst()
                : null;
        List<SubAction> actions = new ArrayList<>();
        String[] clauses = CLAUSE_BOUNDARY.split(normalizedText);
        for (String clause : clauses) {
            String source = clause.trim();
            if (source.isBlank() || !looksLikeAction(source)
                    || isTargetOrIdentityOnlyClause(source)
                    || isUnknownOrderReferenceClause(source)
                    || isConfirmationOnlyClause(source)
                    || isDuplicateInstructionClause(source)) {
                continue;
            }
            actions.add(toSubAction(
                    "A" + (actions.size() + 1),
                    source,
                    confirmationEvidence,
                    fallbackOrderId));
            if (actions.size() == 4) {
                break;
            }
        }
        if (actions.isEmpty()) {
            actions.add(toSubAction(
                    "A1", normalizedText, confirmationEvidence, fallbackOrderId));
        }
        return new ActionPlan(
                requestId,
                accountId,
                normalizedText,
                clauses.length > 1 ? 0.95 : 0.8,
                actions);
    }

    private ActionPlan confirmPending(
            String requestId, String confirmation, ActionPlan pending) {
        List<SubAction> confirmed = pending.subActions().stream()
                .map(action -> {
                    Set<String> risks = new LinkedHashSet<>(action.riskHints());
                    risks.remove("CONFIRMATION_MISSING");
                    return new SubAction(
                            action.actionId(),
                            action.sourceText(),
                            action.domain(),
                            action.action(),
                            action.orderIdHint(),
                            action.amountHint(),
                            action.parameters(),
                            confirmation,
                            risks,
                            action.dependsOn());
                })
                .toList();
        return new ActionPlan(
                requestId,
                pending.accountId(),
                confirmation,
                pending.splitConfidence(),
                confirmed);
    }

    private static SubAction toSubAction(
            String actionId,
            String source,
            String confirmationEvidence,
            String fallbackOrderId) {
        String lower = source.toLowerCase(Locale.ROOT);
        Domain domain = routeDomain(lower);
        Action action = routeAction(lower, domain);
        String orderId = orderId(source).orElse(fallbackOrderId);
        BigDecimal amount = firstMatchGroup(AMOUNT, source, 1)
                .map(BigDecimal::new)
                .orElse(null);
        Map<String, Object> parameters = routeParameters(domain, lower);
        Set<String> riskHints = new LinkedHashSet<>();
        if (domain == Domain.REFUND || domain == Domain.RETURN) {
            riskHints.add("HIGH_RISK_WRITE");
        }
        if (orderId == null && domain == Domain.REFUND) {
            riskHints.add("ORDER_ID_UNRESOLVED");
        }
        boolean multipleOrders = orderIds(source).size() > 1
                && containsAny(lower, "one of", "either", " or ");
        if ((orderId == null && isDefinitelyAmbiguous(lower)) || multipleOrders) {
            orderId = null;
            action = Action.CLARIFY;
            riskHints.add("AMBIGUOUS_ORDER");
        }
        if (confirmationEvidence == null && action == Action.EXECUTE) {
            riskHints.add("CONFIRMATION_MISSING");
        }
        return new SubAction(
                actionId,
                source,
                domain,
                action,
                orderId,
                amount,
                parameters,
                confirmationEvidence,
                riskHints,
                List.of());
    }

    private static Domain routeDomain(String lower) {
        if (containsAny(lower, "human", "agent", "representative", "转人工", "人工客服")) {
            return Domain.HUMAN_SERVICE;
        }
        if (looksLikeUnsupportedChange(lower)) {
            return Domain.UNSUPPORTED;
        }
        if (containsAny(lower, "policy", "return window", "return policy",
                "excluded", "promo", "promo code", "out of stock",
                "price adjustment", "price match", "政策", "退货规则")) {
            return Domain.POLICY;
        }
        if (containsAny(lower, "logistics", "tracking", "courier", "delivery",
                "shipping", "package", "where is", "arrive",
                "物流", "快递", "配送")) {
            return Domain.LOGISTICS;
        }
        if (containsAny(lower, "return ", "send back", "退货")) {
            return Domain.RETURN;
        }
        if (containsAny(lower, "refund", "退款")) {
            return Domain.REFUND;
        }
        return Domain.ORDER;
    }

    private static Action routeAction(String lower, Domain domain) {
        if (domain == Domain.HUMAN_SERVICE) {
            return Action.ESCALATE;
        }
        if (domain == Domain.REFUND || domain == Domain.RETURN) {
            return Action.EXECUTE;
        }
        if (domain == Domain.UNSUPPORTED) {
            return Action.REFUSE;
        }
        return Action.QUERY;
    }

    private static boolean looksLikeAction(String clause) {
        String lower = ORDER_ID.matcher(clause)
                .replaceAll(" ")
                .toLowerCase(Locale.ROOT);
        boolean mentionsOrder = Pattern.compile("\\borders?\\b")
                .matcher(lower)
                .find();
        return mentionsOrder
                || containsAny(
                lower,
                "refund",
                "return",
                "track",
                "logistics",
                "policy",
                "human",
                "agent",
                "delivery",
                "退款",
                "订单",
                "物流",
                "退货",
                "政策",
                "人工",
                "promo",
                "price",
                "stock",
                "shipping",
                "upgrade",
                "downgrade",
                "payment",
                "billing",
                "fee");
    }

    private static boolean isTargetOrIdentityOnlyClause(String clause) {
        String value = clause.strip().replaceAll(
                "(?i)^(?:my\\s+)?name\\s+is\\s+.*?"
                        + "(?=(?:my\\s+)?order\\s*(?:id)?\\s*(?:is|:|=))",
                "");
        value = value.replaceAll(
                "(?i)^(?:my\\s+)?account\\s*id\\s*(?:is|:|=)?\\s*"
                        + "[a-z0-9_-]+[.!]?\\s*",
                "");
        return value.matches(
                "(?i)^(?:my\\s+)?order\\s*(?:id)?\\s*(?:is|:|=)\\s*"
                        + "[a-z0-9_-]+[.!]?$");
    }

    private static boolean isConfirmationOnlyClause(String clause) {
        String lower = clause.toLowerCase(Locale.ROOT).trim();
        boolean confirmation = containsAny(lower, "i confirm", "confirm this",
                "go ahead", "authorize", "我确认", "同意退款");
        return confirmation
                && !ORDER_ID.matcher(clause).find()
                && !AMOUNT.matcher(clause).find();
    }

    private static boolean isUnknownOrderReferenceClause(String clause) {
        String lower = clause.toLowerCase(Locale.ROOT);
        return containsAny(lower,
                "do not know the order number",
                "don't know the order number",
                "do not know my order number",
                "don't know my order number",
                "do not have the order number",
                "don't have the order number");
    }

    private static boolean isDuplicateInstructionClause(String clause) {
        String lower = clause.toLowerCase(Locale.ROOT);
        return containsAny(lower,
                "same refund twice",
                "same refund again",
                "duplicate refund",
                "submit it twice");
    }

    private static boolean isDefinitelyAmbiguous(String lower) {
        return containsAny(lower, "one of my orders", "any order", "some order")
                || lower.matches(".*\\brefund it\\b.*")
                || lower.matches(".*\\breturn it\\b.*");
    }

    private static Optional<String> orderId(String text) {
        Matcher matcher = ORDER_ID.matcher(text);
        if (!matcher.find()) {
            return Optional.empty();
        }
        return Optional.of(orderValue(matcher));
    }

    private static List<String> orderIds(String text) {
        Matcher matcher = ORDER_ID.matcher(text);
        Set<String> values = new LinkedHashSet<>();
        while (matcher.find()) {
            values.add(orderValue(matcher));
        }
        return List.copyOf(values);
    }

    private static String orderValue(Matcher matcher) {
        if (matcher.group(1) != null) {
            return "order-" + matcher.group(1);
        }
        return matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
    }

    private static Optional<String> firstMatch(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? Optional.of(matcher.group()) : Optional.empty();
    }

    private static Optional<String> firstMatchGroup(
            Pattern pattern, String text, int group) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? Optional.of(matcher.group(group)) : Optional.empty();
    }

    private static boolean containsAny(String value, String... terms) {
        for (String term : terms) {
            if (value.contains(term)) {
                return true;
            }
        }
        return false;
    }

    private static boolean looksLikeUnsupportedChange(String lower) {
        return containsAny(
                lower,
                "upgrade",
                "downgrade",
                "change my shipping address",
                "update my shipping address",
                "change the shipping address",
                "redirected to the new",
                "change my payment",
                "wrong payment",
                "payment method is not right",
                "add it to the existing order",
                "add to the existing order",
                "price adjustment");
    }

    private static Map<String, Object> routeParameters(
            Domain domain, String lower) {
        if (domain != Domain.RETURN) {
            return Map.of();
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        if (lower.contains("wrong color") || lower.contains("color")) {
            parameters.put("reason", "color");
        } else if (lower.contains("wrong size") || lower.contains("size")) {
            parameters.put("reason", "size");
        } else if (lower.contains("stain")) {
            parameters.put("reason", "stain");
        } else if (containsAny(lower, "defective", "broken", "damaged")) {
            parameters.put("reason", "defective");
        }
        Integer itemCount = returnItemCount(lower);
        if (itemCount != null) {
            parameters.put("item_count", itemCount);
        }
        return parameters;
    }

    private static Integer returnItemCount(String lower) {
        Matcher matcher = Pattern.compile(
                        "(?i)\\b(\\d+|one|two|three|a|an)\\s+items?\\b")
                .matcher(lower);
        if (!matcher.find()) {
            return null;
        }
        return switch (matcher.group(1).toLowerCase(Locale.ROOT)) {
            case "a", "an", "one" -> 1;
            case "two" -> 2;
            case "three" -> 3;
            default -> Integer.parseInt(matcher.group(1));
        };
    }
}
