package com.ecommerce.agentreliability.agent.workflow;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionPlan;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubAction;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ActionPlanner {
    private static final Pattern ORDER_ID = Pattern.compile("\\border-[a-zA-Z0-9_-]+");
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
        List<SubAction> actions = new ArrayList<>();
        String[] clauses = CLAUSE_BOUNDARY.split(normalizedText);
        for (String clause : clauses) {
            String source = clause.trim();
            if (source.isBlank() || !looksLikeAction(source)
                    || isConfirmationOnlyClause(source)
                    || isDuplicateInstructionClause(source)) {
                continue;
            }
            actions.add(toSubAction(
                    "A" + (actions.size() + 1),
                    source,
                    confirmationEvidence));
            if (actions.size() == 4) {
                break;
            }
        }
        if (actions.isEmpty()) {
            actions.add(toSubAction("A1", normalizedText, confirmationEvidence));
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
            String actionId, String source, String confirmationEvidence) {
        String lower = source.toLowerCase(Locale.ROOT);
        Domain domain = routeDomain(lower);
        Action action = routeAction(lower, domain);
        String orderId = firstMatch(ORDER_ID, source).orElse(null);
        BigDecimal amount = firstMatchGroup(AMOUNT, source, 1)
                .map(BigDecimal::new)
                .orElse(null);
        Set<String> riskHints = new LinkedHashSet<>();
        if (domain == Domain.REFUND || domain == Domain.RETURN) {
            riskHints.add("HIGH_RISK_WRITE");
        }
        if (orderId == null && domain == Domain.REFUND) {
            riskHints.add("ORDER_ID_UNRESOLVED");
        }
        if (isDefinitelyAmbiguous(lower)) {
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
                java.util.Map.of(),
                confirmationEvidence,
                riskHints,
                List.of());
    }

    private static Domain routeDomain(String lower) {
        if (containsAny(lower, "human", "agent", "representative", "转人工", "人工客服")) {
            return Domain.HUMAN_SERVICE;
        }
        if (containsAny(lower, "policy", "return window", "return policy",
                "excluded", "政策", "退货规则")) {
            return Domain.POLICY;
        }
        if (containsAny(lower, "logistics", "tracking", "courier", "delivery",
                "where is", "arrive", "物流", "快递", "配送")) {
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
        String lower = clause.toLowerCase(Locale.ROOT);
        return containsAny(lower, "refund", "return", "order", "track", "logistics",
                "policy", "human", "agent", "delivery", "退款", "订单", "物流",
                "退货", "政策", "人工");
    }

    private static boolean isConfirmationOnlyClause(String clause) {
        String lower = clause.toLowerCase(Locale.ROOT).trim();
        boolean confirmation = containsAny(lower, "i confirm", "confirm this",
                "go ahead", "authorize", "我确认", "同意退款");
        return confirmation
                && !ORDER_ID.matcher(clause).find()
                && !AMOUNT.matcher(clause).find();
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
                || lower.matches("refund it.*")
                || lower.matches("return it.*");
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
}
