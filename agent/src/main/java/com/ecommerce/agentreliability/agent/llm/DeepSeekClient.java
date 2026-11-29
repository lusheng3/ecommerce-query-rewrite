package com.ecommerce.agentreliability.agent.llm;

import com.ecommerce.agentreliability.agent.config.AgentConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class DeepSeekClient implements LlmClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AgentConfig config;
    private final HttpClient httpClient;

    public DeepSeekClient(AgentConfig config) {
        this.config = config.requireApiKey();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build();
    }

    @Override
    public LlmResponse chat(List<ChatMessage> messages) throws Exception {
        ObjectNode request = MAPPER.createObjectNode();
        request.put("model", config.model());
        request.put("temperature", config.temperature());
        request.put("max_tokens", 1500);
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
                        MAPPER.writeValueAsString(request), StandardCharsets.UTF_8))
                .build();
        CompletableFuture<HttpResponse<String>> future = httpClient.sendAsync(
                httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        HttpResponse<String> response;
        try {
            response = future.get(
                    config.timeout().plusSeconds(5).toMillis(),
                    TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            future.cancel(true);
            throw new IOException(
                    "LLM request exceeded hard timeout of "
                            + config.timeout().plusSeconds(5).toSeconds()
                            + " seconds",
                    exception);
        } catch (ExecutionException exception) {
            future.cancel(true);
            Throwable cause = exception.getCause();
            if (cause instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("LLM request failed", cause);
        } catch (InterruptedException exception) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw exception;
        }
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
