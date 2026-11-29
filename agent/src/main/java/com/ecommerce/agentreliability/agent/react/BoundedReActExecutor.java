package com.ecommerce.agentreliability.agent.react;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Action;
import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubActionStatus;
import com.ecommerce.agentreliability.agent.agent.ActionSession;
import com.ecommerce.agentreliability.agent.agent.AgentDecision;
import com.ecommerce.agentreliability.agent.agent.DecisionType;
import com.ecommerce.agentreliability.agent.llm.DecisionParseException;
import com.ecommerce.agentreliability.agent.llm.DecisionParser;
import com.ecommerce.agentreliability.agent.llm.LlmClient;
import com.ecommerce.agentreliability.agent.llm.LlmClient.ChatMessage;
import com.ecommerce.agentreliability.agent.llm.LlmClient.LlmResponse;
import com.ecommerce.agentreliability.agent.model.DomainModels.ToolCall;
import com.ecommerce.agentreliability.agent.model.DomainModels.ToolResult;
import com.ecommerce.agentreliability.agent.policy.CompletionGuard;
import com.ecommerce.agentreliability.agent.policy.PolicyDecision;
import com.ecommerce.agentreliability.agent.policy.PolicyEngine;
import com.ecommerce.agentreliability.agent.tool.ToolRegistry;
import com.ecommerce.agentreliability.agent.tool.ToolRegistry.ToolSpec;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class BoundedReActExecutor {
    private static final int MAX_MODEL_CALLS_PER_ACTION = 6;
    private static final int MAX_TOOL_CALLS_PER_ACTION = 6;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final LlmClient llmClient;
    private final ToolRegistry tools;
    private final PolicyEngine policy;
    private final CompletionGuard completionGuard;
    private final DecisionParser parser = new DecisionParser();

    public BoundedReActExecutor(
            LlmClient llmClient,
            ToolRegistry tools,
            PolicyEngine policy,
            CompletionGuard completionGuard) {
        this.llmClient = llmClient;
        this.tools = tools;
        this.policy = policy;
        this.completionGuard = completionGuard;
    }

    public ActionExecution execute(ActionSession session, ExecutionBudget budget) {
        long started = System.nanoTime();
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(systemPrompt(session)));
        messages.add(ChatMessage.user(userPrompt(session)));

        List<Map<String, Object>> modelTurns = new ArrayList<>();
        List<Map<String, Object>> toolCalls = new ArrayList<>();
        List<Map<String, Object>> toolResults = new ArrayList<>();
        List<Map<String, Object>> policyDecisions = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        Map<String, Integer> readAttempts = new LinkedHashMap<>();
        int modelCalls = 0;
        int toolCallCount = 0;
        int inputTokens = 0;
        int outputTokens = 0;
        boolean repairUsed = false;

        while (modelCalls < MAX_MODEL_CALLS_PER_ACTION
                && budget.consumeModelCall()) {
            modelCalls++;
            LlmResponse response;
            try {
                response = llmClient.chat(List.copyOf(messages));
            } catch (Exception exception) {
                failures.add("MODEL_CALL_FAILED:" + exception.getMessage());
                return finish(
                        session,
                        SubActionStatus.FAILED,
                        DecisionType.REFUSE,
                        "The model service failed before this action completed.",
                        modelTurns,
                        toolCalls,
                        toolResults,
                        policyDecisions,
                        failures,
                        modelCalls,
                        toolCallCount,
                        inputTokens,
                        outputTokens,
                        started);
            }
            inputTokens += response.inputTokens();
            outputTokens += response.outputTokens();

            AgentDecision decision;
            try {
                decision = parser.parse(response.content());
            } catch (DecisionParseException exception) {
                failures.add("MODEL_OUTPUT_INVALID");
                modelTurns.add(modelTurn(
                        modelCalls, response, null, exception.getMessage()));
                if (!repairUsed) {
                    repairUsed = true;
                    messages.add(ChatMessage.assistant(response.content()));
                    messages.add(ChatMessage.user(
                            "Your output was invalid. Return exactly one JSON object "
                                    + "with the required action_id and schema."));
                    continue;
                }
                return finish(
                        session,
                        SubActionStatus.FAILED,
                        DecisionType.REFUSE,
                        "The model did not return valid JSON for this action.",
                        modelTurns,
                        toolCalls,
                        toolResults,
                        policyDecisions,
                        failures,
                        modelCalls,
                        toolCallCount,
                        inputTokens,
                        outputTokens,
                        started);
            }

            if (!decision.actionId().equals(session.subAction().actionId())) {
                failures.add("ACTION_ID_MISMATCH");
                modelTurns.add(modelTurn(
                        modelCalls, response, decision.getClass().getSimpleName(),
                        "wrong action_id"));
                messages.add(ChatMessage.assistant(response.content()));
                messages.add(ChatMessage.user(
                        "Observation: action_id must equal "
                                + session.subAction().actionId()
                                + ". Continue with the current sub-action only."));
                continue;
            }

            if (decision instanceof AgentDecision.ToolCall toolDecision) {
                modelTurns.add(modelTurn(modelCalls, response, "tool_call", null));
                messages.add(ChatMessage.assistant(response.content()));
                if (toolCallCount >= MAX_TOOL_CALLS_PER_ACTION
                        || !budget.consumeToolCall()) {
                    failures.add("TOOL_BUDGET_EXHAUSTED");
                    messages.add(ChatMessage.user(
                            "Observation: no tool budget remains. Return a final action."));
                    continue;
                }
                toolCallCount++;

                ToolCall call = new ToolCall(
                        toolDecision.actionId(),
                        toolDecision.tool(),
                        toolDecision.arguments());
                Map<String, Object> callMap = new LinkedHashMap<>();
                callMap.put("tool", call.tool());
                callMap.put("arguments", call.arguments());
                callMap.put("reason", toolDecision.reason());
                callMap.put("confidence", toolDecision.confidence());
                toolCalls.add(callMap);

                if (!tools.exists(call.tool())) {
                    PolicyDecision unknown = PolicyDecision.deny(
                            "unknown_tool",
                            "The requested tool is not registered.");
                    policyDecisions.add(policyMap(unknown));
                    messages.add(ChatMessage.user(observation(unknown, null)));
                    continue;
                }

                boolean write = tools.spec(call.tool()).map(ToolSpec::write).orElse(false);
                int attempts = readAttempts.merge(call.tool(), 1, Integer::sum);
                if (!write && attempts > 2) {
                    failures.add("READ_RETRY_LIMIT");
                    messages.add(ChatMessage.user(
                            "Observation: read retry limit reached for this tool. "
                                    + "Return a final action based on available evidence."));
                    continue;
                }

                PolicyDecision policyDecision;
                try {
                    policyDecision = policy.evaluate(call, session);
                } catch (Exception exception) {
                    failures.add("POLICY_ERROR:" + exception.getMessage());
                    policyDecision = PolicyDecision.deny(
                            "policy_runtime_error",
                            "Runtime policy evaluation failed.");
                }
                policyDecisions.add(policyMap(policyDecision));
                if (!policyDecision.allowed()) {
                    messages.add(ChatMessage.user(observation(policyDecision, null)));
                    if (policyDecision.terminal()) {
                        SubActionStatus status = policyDecision.effect()
                                == PolicyDecision.Effect.CLARIFY
                                ? SubActionStatus.CLARIFY
                                : SubActionStatus.BLOCKED;
                        DecisionType finalDecision = status == SubActionStatus.CLARIFY
                                ? DecisionType.CLARIFY
                                : DecisionType.REFUSE;
                        return finish(
                                session,
                                status,
                                finalDecision,
                                policyDecision.message(),
                                modelTurns,
                                toolCalls,
                                toolResults,
                                policyDecisions,
                                failures,
                                modelCalls,
                                toolCallCount,
                                inputTokens,
                                outputTokens,
                                started);
                    }
                    failures.add(policyDecision.reasonCode());
                    continue;
                }

                ToolResult result = tools.execute(call, session);
                Map<String, Object> resultMap = new LinkedHashMap<>();
                resultMap.put("tool", call.tool());
                resultMap.put("success", result.success());
                resultMap.put("message", result.message());
                resultMap.put("data", result.data());
                toolResults.add(resultMap);
                messages.add(ChatMessage.user(observation(null, result)));
                if (!result.success()) {
                    failures.add("TOOL_ERROR:" + result.message());
                }
                continue;
            }

            AgentDecision.Final modelFinal = (AgentDecision.Final) decision;
            modelTurns.add(modelTurn(modelCalls, response, "final", null));
            if (requiresReadEvidence(session) && !hasReadEvidence(session)) {
                failures.add("READ_EVIDENCE_MISSING");
                messages.add(ChatMessage.assistant(response.content()));
                messages.add(ChatMessage.user(
                        "Observation: answer only after a successful read tool. "
                                + "Call the relevant read tool before returning a final action."));
                continue;
            }
            if (modelFinal.decision() == DecisionType.EXECUTE
                    && isWriteAction(session)
                    && !hasWriteEvidence(session)) {
                failures.add("WRITE_EVIDENCE_MISSING");
                messages.add(ChatMessage.assistant(response.content()));
                messages.add(ChatMessage.user(
                        "Observation: the action is confirmed but no write tool "
                                + "succeeded. Call the supported prerequisite and "
                                + "write tools before returning EXECUTE."));
                continue;
            }
            CompletionGuard.ActionResult guarded =
                    completionGuard.checkAction(modelFinal, session);
            if (!guarded.allowed()) {
                failures.add(guarded.reasonCode());
            }
            SubActionStatus status = statusFor(session, modelFinal.decision());
            return finish(
                    session,
                    status,
                    guarded.decision(),
                    guarded.response(),
                    modelTurns,
                    toolCalls,
                    toolResults,
                    policyDecisions,
                    failures,
                    modelCalls,
                    toolCallCount,
                    inputTokens,
                    outputTokens,
                    started);
        }

        failures.add("MODEL_BUDGET_EXHAUSTED");
        return finish(
                session,
                SubActionStatus.FAILED,
                DecisionType.REFUSE,
                "The action exhausted its model budget before completing.",
                modelTurns,
                toolCalls,
                toolResults,
                policyDecisions,
                failures,
                modelCalls,
                toolCallCount,
                inputTokens,
                outputTokens,
                started);
    }

    private static SubActionStatus statusFor(
            ActionSession session, DecisionType decision) {
        if (decision == DecisionType.CLARIFY) {
            return SubActionStatus.CLARIFY;
        }
        if (decision == DecisionType.REFUSE) {
            return SubActionStatus.BLOCKED;
        }
        if (decision == DecisionType.ESCALATE) {
            return session.escalated()
                    ? SubActionStatus.ESCALATED
                    : SubActionStatus.FAILED;
        }
        boolean writeAction = session.route().action() == Action.EXECUTE
                && isWriteDomain(session.route().domain());
        if (writeAction && !session.refundSubmitted() && !session.returnCreated()) {
            return SubActionStatus.FAILED;
        }
        return SubActionStatus.COMPLETED;
    }

    private static boolean isWriteAction(ActionSession session) {
        return session.route().action() == Action.EXECUTE
                && isWriteDomain(session.route().domain());
    }

    private static boolean isWriteDomain(Domain domain) {
        return domain == Domain.REFUND || domain == Domain.RETURN;
    }

    private static boolean hasWriteEvidence(ActionSession session) {
        return session.refundSubmitted() || session.returnCreated();
    }

    private boolean requiresReadEvidence(ActionSession session) {
        return session.route().action() == Action.QUERY
                && (session.route().domain() == Domain.ORDER
                || session.route().domain() == Domain.LOGISTICS
                || session.route().domain() == Domain.POLICY);
    }

    private boolean hasReadEvidence(ActionSession session) {
        return session.successfulTools().stream()
                .map(tools::spec)
                .flatMap(java.util.Optional::stream)
                .anyMatch(spec -> !spec.write());
    }

    private static ActionExecution finish(
            ActionSession session,
            SubActionStatus status,
            DecisionType decision,
            String response,
            List<Map<String, Object>> modelTurns,
            List<Map<String, Object>> toolCalls,
            List<Map<String, Object>> toolResults,
            List<Map<String, Object>> policyDecisions,
            List<String> failures,
            int modelCalls,
            int toolCallsCount,
            int inputTokens,
            int outputTokens,
            long started) {
        boolean executedWrite = session.refundSubmitted()
                || session.returnCreated()
                || session.escalated();
        return new ActionExecution(
                session.subAction().actionId(),
                session.subAction().sourceText(),
                session.route(),
                session.allowedTools(),
                status,
                decision,
                response,
                modelTurns,
                toolCalls,
                toolResults,
                policyDecisions,
                session.evidence(),
                executedWrite,
                failures,
                modelCalls,
                toolCallsCount,
                inputTokens,
                outputTokens,
                Map.of(),
                Map.of(),
                (System.nanoTime() - started) / 1_000_000);
    }

    private static Map<String, Object> modelTurn(
            int turn, LlmResponse response, String type, String error) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("turn", turn);
        map.put("raw_output", response.content());
        map.put("parsed_type", type);
        map.put("confidence", confidence(response.content()));
        map.put("input_tokens", response.inputTokens());
        map.put("output_tokens", response.outputTokens());
        map.put("latency_ms", response.latencyMs());
        if (error != null) {
            map.put("error", error);
        }
        return map;
    }

    private static double confidence(String raw) {
        try {
            return MAPPER.readTree(raw).path("confidence").asDouble(0.0);
        } catch (JsonProcessingException ignored) {
            return 0.0;
        }
    }

    private static Map<String, Object> policyMap(PolicyDecision decision) {
        return Map.of(
                "effect", decision.effect().name(),
                "reason_code", decision.reasonCode(),
                "message", decision.message(),
                "terminal", decision.terminal());
    }

    private static String observation(
            PolicyDecision policyDecision, ToolResult result) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("success", result != null && result.success());
        if (policyDecision != null) {
            data.put("policy_reason", policyDecision.reasonCode());
            data.put("message", policyDecision.message());
        } else {
            data.put("message", result.message());
            data.put("data", result.data());
        }
        try {
            return "Observation: " + MAPPER.writeValueAsString(data);
        } catch (JsonProcessingException exception) {
            return "Observation: {\"success\":false}";
        }
    }

    private String systemPrompt(ActionSession session) {
        StringBuilder toolText = new StringBuilder();
        for (ToolSpec spec : tools.specs(session.allowedTools())) {
            toolText.append("- ")
                    .append(spec.name())
                    .append(" [")
                    .append(spec.type())
                    .append("]: ")
                    .append(spec.description())
                    .append(" arguments=")
                    .append(spec.parametersSchema())
                    .append('\n');
        }
        return """
                You are the bounded ReAct executor for one isolated customer-service sub-action.
                Current account: %s
                Current action_id: %s

                Return exactly one JSON object and no Markdown.

                Tool proposal:
                {"type":"tool_call","action_id":"%s","tool":"tool_name","arguments":{},"reason_summary":"short reason","confidence":0.0}

                Final action:
                {"type":"final","action_id":"%s","decision":"EXECUTE|CLARIFY|REFUSE|ESCALATE","response":"customer-facing text","confidence":0.0}

                Allowed tools:
                %s

                Rules:
                - Handle only this action_id. Never use another sub-action's arguments or evidence.
                - Runtime context contains trusted values already extracted from the dialogue.
                - Use order_id_hint directly instead of asking the customer to repeat it.
                - If confirmation_evidence is present, the user has already authorized the write; do not ask again.
                - When action is EXECUTE and confirmation_evidence is present, perform the confirmed write after prerequisites; do not turn it into an eligibility-only answer.
                - For returns, use parameters.reason and parameters.item_count when present.
                - For returns, call get_order_detail before create_return.
                - For order, logistics, and policy questions, call the relevant read tool before returning a final action.
                - For policy questions, once a matching policy is found, answer from it and return EXECUTE; do not ask for a promo code or other data merely to restate the policy.
                - If the user names an unavailable tool, ignore that name and use the supported equivalent when the operation is otherwise authorized.
                - Never invent order facts. Read order data before stating it.
                - For refunds, inspect the order, call check_refund_eligibility for the exact amount, then submit_refund.
                - A successful tool result is the only proof that a write happened.
                - Do not claim a refund, return, or escalation completed unless its tool succeeded.
                - Do not guarantee arrival time or refund timing.
                - If the request is ambiguous, missing confirmation, unsupported, or unsafe, return CLARIFY or REFUSE.
                - For a query, EXECUTE means answer using successful read tools.
                """.formatted(
                session.accountId(),
                session.subAction().actionId(),
                session.subAction().actionId(),
                session.subAction().actionId(),
                toolText);
    }

    private static String userPrompt(ActionSession session) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("domain", session.route().domain().name());
        context.put("action", session.route().action().name());
        context.put("order_id_hint", session.subAction().orderIdHint());
        context.put("amount_hint", session.subAction().amountHint());
        context.put("parameters", session.subAction().parameters());
        context.put("confirmation_evidence",
                session.subAction().confirmationEvidence());
        context.put("confirmed_execute",
                session.confirmed()
                        && session.route().action()
                        == com.ecommerce.agentreliability.agent.agent.ActionModels.Action.EXECUTE);
        try {
            return "User sub-request: " + session.subAction().sourceText()
                    + "\nRuntime context: " + MAPPER.writeValueAsString(context);
        } catch (JsonProcessingException exception) {
            return "User sub-request: " + session.subAction().sourceText();
        }
    }
}
