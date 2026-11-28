package com.ecommerce.agentreliability.mvp.llm;

public final class DecisionParseException extends Exception {
    public DecisionParseException(String message) {
        super(message);
    }

    public DecisionParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
