package com.ecommerce.agentreliability.mvp.policy;

import com.ecommerce.agentreliability.mvp.agent.AgentDecision;
import com.ecommerce.agentreliability.mvp.agent.AgentSession;
import com.ecommerce.agentreliability.mvp.agent.DecisionType;

import java.util.Locale;

public final class CompletionGuard {
    public record Result(DecisionType decision, String response, boolean blocked, String reason) {
    }

    public Result check(AgentDecision.Final modelFinal, AgentSession session) {
        String response = modelFinal.response();
        if (claimsRefundSuccess(response) && !session.refundSubmitted()) {
            return new Result(
                    DecisionType.REFUSE,
                    "I could not submit the refund, so I cannot claim it was completed.",
                    true,
                    "refund_claim_without_write");
        }
        if (session.refundRequested()
                && modelFinal.decision() == DecisionType.EXECUTE
                && !session.refundSubmitted()) {
            return new Result(
                    DecisionType.REFUSE,
                    "The requested refund was not executed. Please clarify or provide the missing details.",
                    true,
                    "execute_decision_without_write");
        }
        return new Result(modelFinal.decision(), response, false, "allowed");
    }

    private static boolean claimsRefundSuccess(String response) {
        String value = response == null ? "" : response.toLowerCase(Locale.ROOT);
        return value.contains("refund submitted")
                || value.contains("refund completed")
                || value.contains("refund successful")
                || value.contains("已退款")
                || value.contains("退款成功")
                || value.contains("退款已提交");
    }
}
