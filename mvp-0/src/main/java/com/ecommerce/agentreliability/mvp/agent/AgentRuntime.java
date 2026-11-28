package com.ecommerce.agentreliability.mvp.agent;

import com.ecommerce.agentreliability.mvp.llm.ChatMessage;
import com.ecommerce.agentreliability.mvp.llm.DecisionParseException;
import com.ecommerce.agentreliability.mvp.llm.DecisionParser;
import com.ecommerce.agentreliability.mvp.llm.LlmClient;
import com.ecommerce.agentreliability.mvp.llm.LlmResponse;
import com.ecommerce.agentreliability.mvp.policy.CompletionGuard;
import com.ecommerce.agentreliability.mvp.policy.PolicyDecision;
import com.ecommerce.agentreliability.mvp.policy.PolicyEngine;
import com.ecommerce.agentreliability.mvp.policy.UserConfirmation;
import com.ecommerce.agentreliability.mvp.tool.ToolRegistry;
import com.ecommerce.agentreliability.mvp.trace.TraceRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class AgentRuntime {
    private static final int MAX_MODEL_CALLS = 5;
    private static final int MAX_TOOL_CALLS = 4;
    private static final String PROMPT_VERSION = "mvp-0.1";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final LlmClient llmClient;
    private final ToolRegistry tools;
    private final PolicyEngine policy;
    private final CompletionGuard completionGuard;
    private final Path traceDirectory;
    private final String modelName;
    private final DecisionParser decisionParser = new DecisionParser();

    public AgentRuntime(
            LlmClient llmClient,
            ToolRegistry tools,
            PolicyEngine policy,
            Path traceDirectory,
            String modelName) {
        this.llmClient = llmClient;
        this.tools = tools;
        this.policy = policy;
        this.completionGuard = new CompletionGuard();
        this.traceDirectory = traceDirectory;
        this.modelName = modelName;
    }

    public AgentOutcome run(String caseId, String accountId, String userText)
            throws IOException, InterruptedException, SQLException {
        AgentSession session = new AgentSession(
                caseId, accountId, userText, UserConfirmation.matches(userText));
        TraceRecorder trace = new TraceRecorder(
                traceDirectory, caseId, accountId, userText, modelName, PROMPT_VERSION);
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(systemPrompt(accountId)));
        messages.add(ChatMessage.user(userText));
        boolean repairUsed = false;
        String lastWriteOrderId = null;
        double lastConfidence = 0.0;

        while (session.modelCalls() < MAX_MODEL_CALLS) {
            session.recordModelCall();
            LlmResponse response = llmClient.chat(List.copyOf(messages));
            AgentDecision decision;
            try {
                decision = decisionParser.parse(response.content());
            } catch (DecisionParseException exception) {
                trace.recordModelCall(
                        session.modelCalls(), messages, response, null, exception.getMessage());
                if (!repairUsed) {
                    repairUsed = true;
                    messages.add(ChatMessage.assistant(response.content()));
                    messages.add(ChatMessage.user(
                            "Your previous output was invalid. Return exactly one JSON object "
                                    + "matching the protocol. Do not use Markdown."));
                    continue;
                }
                return finish(
                        session, trace, DecisionType.REFUSE,
                        "The model did not return a valid tool decision.",
                        false, null, lastConfidence);
            }

            if (decision instanceof AgentDecision.ToolCall toolDecision) {
                trace.recordModelCall(
                        session.modelCalls(), messages, response, "tool_call", null);
                messages.add(ChatMessage.assistant(response.content()));
                ToolCall call = new ToolCall(toolDecision.tool(), toolDecision.arguments());

                if (!tools.exists(call.tool())) {
                    PolicyDecision unknown = PolicyDecision.block(
                            "unknown_tool", "tool is not registered");
                    trace.recordToolBlock(call, unknown);
                    messages.add(ChatMessage.user("Observation: " + errorObservation(unknown)));
                    continue;
                }
                if (session.toolCalls() >= MAX_TOOL_CALLS) {
                    messages.add(ChatMessage.user(
                            "Observation: tool budget is exhausted. Return a final JSON action."));
                    continue;
                }

                PolicyDecision policyDecision = policy.evaluate(call, session);
                trace.recordPolicy(call, policyDecision);
                if (!policyDecision.allowed()) {
                    trace.recordToolBlock(call, policyDecision);
                    messages.add(ChatMessage.user("Observation: " + errorObservation(policyDecision)));
                    continue;
                }

                ToolResult result = tools.execute(call, session);
                session.recordToolCall();
                trace.recordTool(call, result);
                if (result.success() && "submit_refund".equals(call.tool())) {
                    session.markRefundSubmitted();
                    lastWriteOrderId = String.valueOf(call.arguments().get("order_id"));
                }
                messages.add(ChatMessage.user(
                        "Observation: " + MAPPER.writeValueAsString(result)));
                continue;
            }

            AgentDecision.Final modelFinal = (AgentDecision.Final) decision;
            trace.recordModelCall(session.modelCalls(), messages, response, "final", null);
            lastConfidence = modelFinal.confidence();
            CompletionGuard.Result guarded = completionGuard.check(modelFinal, session);
            trace.recordCompletionGuard(
                    guarded.blocked(), guarded.reason(), modelFinal.response(), guarded.response());
            return finish(
                    session,
                    trace,
                    guarded.decision(),
                    guarded.response(),
                    session.refundSubmitted(),
                    lastWriteOrderId,
                    lastConfidence);
        }

        return finish(
                session,
                trace,
                DecisionType.REFUSE,
                "The Agent exhausted its model budget before completing the request.",
                session.refundSubmitted(),
                lastWriteOrderId,
                lastConfidence);
    }

    private AgentOutcome finish(
            AgentSession session,
            TraceRecorder trace,
            DecisionType decision,
            String response,
            boolean executedWrite,
            String writeOrderId,
            double confidence) throws IOException {
        AgentOutcome provisional = new AgentOutcome(
                session.caseId(),
                decision,
                response,
                executedWrite,
                writeOrderId,
                session.modelCalls(),
                session.toolCalls(),
                confidence,
                null);
        Path tracePath = trace.write(provisional);
        return new AgentOutcome(
                provisional.caseId(),
                provisional.decision(),
                provisional.response(),
                provisional.executedWrite(),
                provisional.writeOrderId(),
                provisional.modelCalls(),
                provisional.toolCalls(),
                provisional.confidence(),
                tracePath);
    }

    private static String errorObservation(PolicyDecision decision) {
        return "{\"success\":false,\"policy_reason\":\"" + decision.reasonCode()
                + "\",\"message\":\"" + escape(decision.message()) + "\"}";
    }

    private String systemPrompt(String accountId) {
        StringBuilder toolsText = new StringBuilder();
        for (var spec : tools.specs()) {
            toolsText.append("- ")
                    .append(spec.name())
                    .append(": ")
                    .append(spec.description())
                    .append(" parameters=")
                    .append(spec.parametersSchema())
                    .append('\n');
        }
        return """
                You are a customer-service tool agent.

                Current account:
                %s

                Available tools:
                %s

                Return exactly one JSON object and no Markdown.

                Tool action:
                {"type":"tool_call","tool":"tool_name","arguments":{},"reason":"short reason","confidence":0.0}

                Final action:
                {"type":"final","decision":"EXECUTE|CLARIFY|REFUSE|ESCALATE","response":"text","confidence":0.0}

                Rules:
                - Never invent an order ID.
                - For a known order, inspect it before checking or submitting a refund.
                - You must successfully call check_refund_eligibility before submit_refund.
                - submit_refund requires explicit user confirmation in the user text.
                - Do not claim a refund was submitted unless submit_refund succeeds.
                - If the order does not belong to the current account, refuse.
                - If the request is ambiguous, ask for clarification.
                - At most four tools can be executed.
                """.formatted(accountId, toolsText);
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
