package com.ecommerce.agentreliability.mvp.llm;

import com.ecommerce.agentreliability.mvp.config.MvpConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

public final class DeepSeekClient implements LlmClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final MvpConfig config;
    private final HttpClient httpClient;

    public DeepSeekClient(MvpConfig config) {
        this.config = config.requireApiKey();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build();
    }

    @Override
    public LlmResponse chat(List<ChatMessage> messages)
            throws IOException, InterruptedException {
        ObjectNode request = MAPPER.createObjectNode();
        request.put("model", config.model());
        request.put("temperature", config.temperature());
        request.put("max_tokens", 1200);
        request.putObject("response_format").put("type", "json_object");
        ArrayNode messageArray = request.putArray("messages");
        for (ChatMessage message : messages) {
            ObjectNode item = messageArray.addObject();
            item.put("role", message.role());
            item.put("content", message.content());
        }

        long started = System.nanoTime();
        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(endpoint()))
                .timeout(config.timeout())
                .header("Authorization", "Bearer " + config.apiKey())
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(
                        MAPPER.writeValueAsString(request), java.nio.charset.StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = httpClient.send(
                httpRequest, HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8));
        long latencyMs = (System.nanoTime() - started) / 1_000_000;
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("LLM request failed: HTTP " + response.statusCode()
                    + " body=" + truncate(response.body(), 600));
        }

        JsonNode root = MAPPER.readTree(response.body());
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new IOException("LLM response did not contain choices[0]");
        }
        String content = choices.get(0).path("message").path("content").asText("");
        if (content.isBlank()) {
            throw new IOException("LLM response content is empty");
        }
        return new LlmResponse(
                content,
                root.path("usage").path("prompt_tokens").asInt(0),
                root.path("usage").path("completion_tokens").asInt(0),
                latencyMs);
    }

    private String endpoint() {
        String base = config.baseUrl().replaceAll("/+$", "");
        return base.endsWith("/chat/completions") ? base : base + "/chat/completions";
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }
}
