package com.ecommerce.agentreliability.mvp.llm;

import com.ecommerce.agentreliability.mvp.agent.AgentDecision;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class DecisionParserTest {
    private final DecisionParser parser = new DecisionParser();

    @Test
    void parsesToolCall() throws Exception {
        AgentDecision decision = parser.parse("""
                {"type":"tool_call","tool":"get_order_detail",
                 "arguments":{"order_id":"order-a"},"confidence":0.9}
                """);
        AgentDecision.ToolCall tool = assertInstanceOf(AgentDecision.ToolCall.class, decision);
        assertEquals("get_order_detail", tool.tool());
        assertEquals("order-a", tool.arguments().get("order_id"));
    }

    @Test
    void parsesJsonInsideMarkdownFence() throws Exception {
        AgentDecision decision = parser.parse("""
                ```json
                {"type":"final","decision":"CLARIFY","response":"Which order?","confidence":0.4}
                ```
                """);
        AgentDecision.Final result = assertInstanceOf(AgentDecision.Final.class, decision);
        assertEquals("CLARIFY", result.decision().name());
        assertEquals("Which order?", result.response());
    }
}
