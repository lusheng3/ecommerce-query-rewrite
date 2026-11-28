package com.ecommerce.agentreliability.agent.workflow;

public final class RequestNormalizer {
    public String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.replace('\u3000', ' ')
                .replaceAll("\\s+", " ")
                .replaceAll("(?i)\\s+then\\s+", ". Then ")
                .trim();
    }
}
