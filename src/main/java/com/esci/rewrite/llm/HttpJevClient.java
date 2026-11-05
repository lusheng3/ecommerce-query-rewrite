package com.esci.rewrite.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Adapter for the TypeSafe "System One" decision endpoint.
 *
 * <p>Wire format:
 * <pre>
 * POST /v1/systemone
 * {"model":"jev-latest","state":"...","questions":{"name":{"type":"choice",
 *   "instructions":"...","criteria":{"option":"description"}}}}
 * </pre>
 * Response: {@code answers[name] = {type, choice, confidence, probabilities}}.
 *
 * <p>The endpoint may be region-blocked. The pipeline treats that as a backend
 * failure and falls back to the constrained chat model, not as a crash.
 */
public final class HttpJevClient implements DecisionClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final HttpClient client;

    public HttpJevClient(String baseUrl, String apiKey) {
        this(baseUrl, apiKey, "jev-latest");
    }

    public HttpJevClient(String baseUrl, String apiKey, String model) {
        this.baseUrl = stripTrailingSlash(baseUrl);
        this.apiKey = apiKey;
        this.model = model;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .build();
    }

    @Override
    public String name() {
        return "jev(" + model + ")";
    }

    @Override
    public DecisionResponse decide(DecisionRequest request) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("state", request.state());

        Map<String, Object> questions = new LinkedHashMap<>();
        for (Map.Entry<String, DecisionQuestion> entry : request.questions().entrySet()) {
            DecisionQuestion question = entry.getValue();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("type", question.type());
            payload.put("instructions", question.instructions());
            payload.put("criteria", question.criteria());
            questions.put(entry.getKey(), payload);
        }
        body.put("questions", questions);

        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/v1/systemone"))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
                .build();

        HttpResponse<String> response = client.send(httpRequest, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IOException("Jev HTTP " + response.statusCode() + ": " + response.body());
        }

        JsonNode root = MAPPER.readTree(response.body());
        JsonNode answersNode = root.path("answers");
        Map<String, DecisionAnswer> answers = new LinkedHashMap<>();
        answersNode.fields().forEachRemaining(entry -> {
            JsonNode node = entry.getValue();
            Map<String, Double> probabilities = new LinkedHashMap<>();
            node.path("probabilities").fields().forEachRemaining(probability ->
                    probabilities.put(probability.getKey(), probability.getValue().asDouble(0.0)));
            answers.put(entry.getKey(), new DecisionAnswer(
                    node.path("choice").asText(""),
                    node.path("confidence").asDouble(0.0),
                    probabilities
            ));
        });
        return new DecisionResponse(answers, name());
    }

    private static String stripTrailingSlash(String value) {
        String result = value == null ? "" : value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
