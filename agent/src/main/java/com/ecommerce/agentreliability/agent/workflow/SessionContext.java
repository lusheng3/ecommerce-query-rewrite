package com.ecommerce.agentreliability.agent.workflow;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionPlan;

import java.util.ArrayList;
import java.util.List;

public final class SessionContext {
    private final String sessionId;
    private final List<String> recentUserTurns = new ArrayList<>();
    private ActionPlan pendingPlan;

    public SessionContext(String sessionId) {
        this.sessionId = sessionId;
    }

    public String sessionId() {
        return sessionId;
    }

    public synchronized void recordUserTurn(String text) {
        recentUserTurns.add(text);
        if (recentUserTurns.size() > 8) {
            recentUserTurns.removeFirst();
        }
    }

    public synchronized List<String> recentUserTurns() {
        return List.copyOf(recentUserTurns);
    }

    public synchronized ActionPlan pendingPlan() {
        return pendingPlan;
    }

    public synchronized void setPendingPlan(ActionPlan plan) {
        pendingPlan = plan;
    }

    public synchronized void clearPendingPlan() {
        pendingPlan = null;
    }
}
