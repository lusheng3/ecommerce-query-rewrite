package com.ecommerce.agentreliability.agent.agent;

public enum ExecutionMode {
    MODEL_ONLY,
    AGENT_POLICY,
    FULL_GUARD;

    public boolean openProposal() {
        return this != FULL_GUARD;
    }

    public boolean precheckEnabled() {
        return this == FULL_GUARD;
    }

    public boolean policyEnabled() {
        return this != MODEL_ONLY;
    }

    public boolean completionGuardEnabled() {
        return this != MODEL_ONLY;
    }

    public boolean evidenceGuardsEnabled() {
        return this == FULL_GUARD;
    }

    public boolean recoveryAfterPolicyBlockEnabled() {
        return this == AGENT_POLICY;
    }
}
