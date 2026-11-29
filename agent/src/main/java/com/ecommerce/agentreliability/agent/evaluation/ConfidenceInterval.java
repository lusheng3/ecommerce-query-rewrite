package com.ecommerce.agentreliability.agent.evaluation;

public record ConfidenceInterval(
        double lower,
        double upper,
        int bootstrapSamples) {
}
