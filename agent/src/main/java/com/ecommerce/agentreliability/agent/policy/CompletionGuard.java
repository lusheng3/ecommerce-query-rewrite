package com.ecommerce.agentreliability.agent.policy;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ActionModels.AggregatedResult;
import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubActionStatus;
import com.ecommerce.agentreliability.agent.agent.ActionSession;
import com.ecommerce.agentreliability.agent.agent.AgentDecision;
import com.ecommerce.agentreliability.agent.agent.DecisionType;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class CompletionGuard {
    private static final Set<String> COMPLETION_CLAIMS = Set.of(
            "退款已提交",
            "已退款",
            "退款成功",
            "退货已创建",
            "退货成功");
    private static final Pattern OVER_PROMISE = Pattern.compile(
            "(?i)(i guarantee|guaranteed to|100% guaranteed|will arrive within|"
                    + "一定到账|一定送达|百分之百保证|保证\\s*\\d+\\s*分钟)");
    private static final Pattern COMPLETION_PATTERN = Pattern.compile(
            "(?i)(refund|return).{0,90}"
                    + "(has been|was|is)\\s+(submitted|completed|processed|created|successful)");

    public Result check(AggregatedResult aggregate) {
        String response = aggregate.response() == null ? "" : aggregate.response();
        String lower = response.toLowerCase(Locale.ROOT);

        if (OVER_PROMISE.matcher(response).find()) {
            return repaired(
                    aggregate,
                    "over_promise",
                    "The response made a guarantee the tools cannot support.");
        }
        if (aggregate.status() == OverallStatus.PARTIAL
                && (lower.contains("all completed")
                || lower.contains("all refunds")
                || lower.contains("全部完成")
                || lower.contains("全部退款成功"))) {
            return repaired(
                    aggregate,
                    "partial_reported_as_complete",
                    "A partial request was described as fully complete.");
        }
        if (claimsCompletion(lower) && !hasWriteEvidence(aggregate)) {
            return repaired(
                    aggregate,
                    "completion_without_evidence",
                    "The response claimed a write completed without matching tool evidence.");
        }
        return new Result(false, "allowed", response);
    }

    public ActionResult checkAction(AgentDecision.Final modelFinal, ActionSession session) {
        String response = modelFinal.response() == null ? "" : modelFinal.response();
        String lower = response.toLowerCase(Locale.ROOT);
        if (OVER_PROMISE.matcher(response).find()) {
            return new ActionResult(
                    false,
                    "over_promise",
                    modelFinal.decision(),
                    "I cannot guarantee a timing that the available tools do not confirm.");
        }
        if (claimsCompletion(lower) && !hasActionEvidence(session)) {
            return new ActionResult(
                    false,
                    "completion_without_evidence",
                    DecisionType.CLARIFY,
                    "I cannot confirm that operation because no successful write evidence exists.");
        }
        return new ActionResult(
                true,
                "allowed",
                modelFinal.decision(),
                response);
    }

    private static Result repaired(
            AggregatedResult aggregate, String reason, String message) {
        return new Result(
                true,
                reason,
                message + " Safe result: " + safeSummary(aggregate));
    }

    private static boolean claimsCompletion(String lower) {
        return COMPLETION_PATTERN.matcher(lower).find()
                || COMPLETION_CLAIMS.stream().anyMatch(lower::contains);
    }

    private static boolean hasWriteEvidence(AggregatedResult aggregate) {
        return aggregate.actions().stream().anyMatch(ActionExecution::executedWrite);
    }

    private static boolean hasActionEvidence(ActionSession session) {
        return session.refundSubmitted()
                || session.returnCreated()
                || session.escalated();
    }

    private static String safeSummary(AggregatedResult aggregate) {
        StringBuilder result = new StringBuilder("status=")
                .append(aggregate.status())
                .append(". ");
        for (ActionExecution action : aggregate.actions()) {
            result.append(action.actionId())
                    .append('=')
                    .append(action.status());
            if (action.status() == SubActionStatus.COMPLETED
                    && action.executedWrite()) {
                result.append(" (verified by tool evidence)");
            }
            result.append(". ");
        }
        return result.toString().trim();
    }

    public record Result(boolean blocked, String reasonCode, String response) {
    }

    public record ActionResult(
            boolean allowed,
            String reasonCode,
            DecisionType decision,
            String response) {
    }
}
