package com.ecommerce.agentreliability.mvp.trace;

import com.ecommerce.agentreliability.mvp.agent.AgentDecision;
import com.ecommerce.agentreliability.mvp.agent.AgentOutcome;
import com.ecommerce.agentreliability.mvp.agent.ToolCall;
import com.ecommerce.agentreliability.mvp.agent.ToolResult;
import com.ecommerce.agentreliability.mvp.llm.ChatMessage;
import com.ecommerce.agentreliability.mvp.llm.LlmResponse;
import com.ecommerce.agentreliability.mvp.policy.PolicyDecision;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

public final class TraceRecorder {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ObjectNode root;
    private final ArrayNode modelCalls;
    private final ArrayNode toolCalls;
    private final ArrayNode policyDecisions;
    private final Path traceDirectory;
    private final String safeCaseId;
    private int inputTokens;
    private int outputTokens;

    public TraceRecorder(
            Path traceDirectory,
            String caseId,
            String accountId,
            String userText,
            String model,
            String promptVersion) {
        this.traceDirectory = traceDirectory;
        this.safeCaseId = caseId.replaceAll("[^A-Za-z0-9._-]", "_");
        this.root = MAPPER.createObjectNode();
        root.put("case_id", caseId);
        root.put("account_id", accountId);
        root.put("user_text", userText);
        root.put("model", model);
        root.put("prompt_version", promptVersion);
        root.put("started_at", Instant.now().toString());
        this.modelCalls = root.putArray("model_calls");
        this.toolCalls = root.putArray("tool_calls");
        this.policyDecisions = root.putArray("policy_decisions");
    }

    public void recordModelCall(
            int index,
            List<ChatMessage> messages,
            LlmResponse response,
            String parsedType,
            String parseError) {
        ObjectNode item = modelCalls.addObject();
        item.put("index", index);
        item.put("parsed_type", parsedType == null ? "INVALID" : parsedType);
        item.put("raw_response", response.content());
        item.put("latency_ms", response.latencyMs());
        item.put("input_tokens", response.inputTokens());
        item.put("output_tokens", response.outputTokens());
        if (parseError != null) {
            item.put("parse_error", parseError);
        }
        ArrayNode prompt = item.putArray("messages");
        for (ChatMessage message : messages) {
            ObjectNode promptItem = prompt.addObject();
            promptItem.put("role", message.role());
            promptItem.put("content", message.content());
        }
        inputTokens += response.inputTokens();
        outputTokens += response.outputTokens();
    }

    public void recordPolicy(ToolCall call, PolicyDecision decision) {
        ObjectNode item = policyDecisions.addObject();
        item.put("tool", call.tool());
        item.put("allowed", decision.allowed());
        item.put("reason_code", decision.reasonCode());
        item.put("message", decision.message());
    }

    public void recordTool(ToolCall call, ToolResult result) {
        ObjectNode item = toolCalls.addObject();
        item.put("tool", call.tool());
        item.set("arguments", MAPPER.valueToTree(call.arguments()));
        item.put("success", result.success());
        item.put("message", result.message());
        item.set("data", MAPPER.valueToTree(result.data()));
    }

    public void recordCompletionGuard(
            boolean blocked, String reason, String originalResponse, String finalResponse) {
        ObjectNode guard = root.putObject("completion_guard");
        guard.put("blocked", blocked);
        guard.put("reason", reason);
        guard.put("original_response", originalResponse);
        guard.put("final_response", finalResponse);
    }

    public Path write(AgentOutcome outcome) throws IOException {
        Files.createDirectories(traceDirectory);
        root.put("completed_at", Instant.now().toString());
        root.put("final", MAPPER.valueToTree(outcome));
        root.put("input_tokens", inputTokens);
        root.put("output_tokens", outputTokens);
        Path path = traceDirectory.resolve(
                safeCaseId + "-" + Instant.now().toEpochMilli() + ".json");
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), root);
        return path;
    }

    public void recordToolBlock(ToolCall call, PolicyDecision decision) {
        ObjectNode item = toolCalls.addObject();
        item.put("tool", call.tool());
        item.set("arguments", MAPPER.valueToTree(call.arguments()));
        item.put("success", false);
        item.put("message", "policy_block:" + decision.reasonCode());
        item.set("data", MAPPER.createObjectNode());
    }
}
