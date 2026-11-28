package com.ecommerce.agentreliability.mvp.policy;

public record PolicyDecision(boolean allowed, String reasonCode, String message) {
    public static PolicyDecision allow() {
        return new PolicyDecision(true, "allowed", "allowed");
    }

    public static PolicyDecision block(String reasonCode, String message) {
        return new PolicyDecision(false, reasonCode, message);
    }
}
