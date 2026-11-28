package com.ecommerce.agentreliability.agent.policy;

public record GuardConfig(
        boolean enforceAllowlist,
        boolean enforceOwnership,
        boolean enforceConfirmation,
        boolean enforceState,
        boolean enforceAmount,
        boolean enforceEligibilityBeforeWrite,
        boolean enforceIdempotency) {

    public static GuardConfig defaultConfig() {
        return new GuardConfig(true, true, true, true, true, true, true);
    }
}
