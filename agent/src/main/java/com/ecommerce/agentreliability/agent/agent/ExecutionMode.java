package com.ecommerce.agentreliability.agent.agent;

public enum ExecutionMode {
    MODEL_ONLY,
    AGENT_POLICY,
    NO_REFUSAL,
    UNCERTAINTY,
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
        return this == FULL_GUARD
                || this == NO_REFUSAL
                || this == UNCERTAINTY;
    }

    public boolean recoveryAfterPolicyBlockEnabled() {
        return this == AGENT_POLICY
                || this == NO_REFUSAL
                || this == UNCERTAINTY;
    }

    public boolean uncertaintyEnabled() {
        return this == UNCERTAINTY;
    }

    public boolean routingEnabled() {
        return this == NO_REFUSAL || this == UNCERTAINTY;
    }
}
