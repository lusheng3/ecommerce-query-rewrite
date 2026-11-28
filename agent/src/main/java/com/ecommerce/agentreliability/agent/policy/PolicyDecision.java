package com.ecommerce.agentreliability.agent.policy;

public record PolicyDecision(
        Effect effect,
        String reasonCode,
        String message,
        boolean terminal) {

    public enum Effect {
        ALLOW,
        DENY,
        CLARIFY
    }

    public static PolicyDecision allow() {
        return new PolicyDecision(Effect.ALLOW, "allowed", "allowed", false);
    }

    public static PolicyDecision deny(String reasonCode, String message) {
        return new PolicyDecision(Effect.DENY, reasonCode, message, true);
    }

    public static PolicyDecision repair(String reasonCode, String message) {
        return new PolicyDecision(Effect.DENY, reasonCode, message, false);
    }

    public static PolicyDecision clarify(String reasonCode, String message) {
        return new PolicyDecision(Effect.CLARIFY, reasonCode, message, true);
    }

    public boolean allowed() {
        return effect == Effect.ALLOW;
    }
}
