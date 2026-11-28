package com.ecommerce.agentreliability.agent.react;

public final class ExecutionBudget {
    private final int maxModelCallsPerRequest;
    private final int maxToolCallsPerRequest;
    private int modelCalls;
    private int toolCalls;

    public ExecutionBudget(int maxModelCallsPerRequest, int maxToolCallsPerRequest) {
        this.maxModelCallsPerRequest = maxModelCallsPerRequest;
        this.maxToolCallsPerRequest = maxToolCallsPerRequest;
    }

    public static ExecutionBudget defaults() {
        return new ExecutionBudget(16, 16);
    }

    public boolean consumeModelCall() {
        if (modelCalls >= maxModelCallsPerRequest) {
            return false;
        }
        modelCalls++;
        return true;
    }

    public boolean consumeToolCall() {
        if (toolCalls >= maxToolCallsPerRequest) {
            return false;
        }
        toolCalls++;
        return true;
    }

    public int modelCalls() {
        return modelCalls;
    }

    public int toolCalls() {
        return toolCalls;
    }
}
