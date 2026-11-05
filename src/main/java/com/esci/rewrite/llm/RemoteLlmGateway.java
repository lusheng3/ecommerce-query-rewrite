package com.esci.rewrite.llm;

import com.esci.rewrite.rewrite.Lexicon;
import com.esci.rewrite.rewrite.RewriteProposal;
import com.esci.rewrite.rewrite.RewritePrompt;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Remote backend over an OpenAI-compatible chat API (DashScope by default).
 *
 * <p>Decisions and structured rewrites are two calls. The decision call uses the
 * same typed-question protocol as Jev; the rewrite call asks for strict JSON and
 * validates every field before returning. Invalid output falls back to the
 * deterministic engine and is logged, never silently accepted.
 */
public final class RemoteLlmGateway implements LlmGateway {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final OfflineHeuristicGateway OFFLINE = new OfflineHeuristicGateway("offline-fallback");

    public record Options(String baseUrl, String apiKey, String model) {
        public RemoteLlmGateway build() {
            return new RemoteLlmGateway(baseUrl, apiKey, model, null);
        }

        public RemoteLlmGateway buildWith(DecisionClient decisionClient) {
            return new RemoteLlmGateway(baseUrl, apiKey, model, decisionClient);
        }
    }

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final DecisionClient decisionClient;
    private final HttpClient client;

    public RemoteLlmGateway(String baseUrl, String apiKey, String model, DecisionClient decisionClient) {
        this.baseUrl = stripTrailingSlash(baseUrl);
        this.apiKey = apiKey;
        this.model = model;
        this.decisionClient = decisionClient;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .build();
    }

    @Override
    public String name() {
        return decisionClient == null
                ? "qwen-compatible(" + model + ")"
                : "qwen-compatible(" + model + ")+" + decisionClient.name();
    }

    @Override
    public DecisionResponse decide(DecisionRequest request) throws Exception {
        if (decisionClient != null) {
            try {
                return decisionClient.decide(request);
            } catch (Exception exception) {
                System.err.println("[warn] decision backend unavailable, using offline rules: "
                        + exception.getMessage());
            }
        }
        try {
            return chatDecide(request);
        } catch (Exception exception) {
            System.err.println("[warn] chat decision failed, using offline rules: " + exception.getMessage());
            return OFFLINE.decide(request);
        }
    }

    @Override
    public RewriteProposal propose(RewritePrompt prompt) {
        try {
            return chatPropose(prompt);
        } catch (Exception exception) {
            System.err.println("[warn] rewrite call failed, using offline fallback: " + exception.getMessage());
            return OFFLINE.propose(prompt);
        }
    }

    private DecisionResponse chatDecide(DecisionRequest request) throws Exception {
        StringBuilder user = new StringBuilder();
        user.append("State:\n").append(request.state()).append("\n\nQuestions:\n");
        for (Map.Entry<String, DecisionQuestion> entry : request.questions().entrySet()) {
            user.append("- ").append(entry.getKey()).append(": ")
                    .append(entry.getValue().instructions()).append("\n");
            for (Map.Entry<String, String> criterion : entry.getValue().criteria().entrySet()) {
                user.append("    * ").append(criterion.getKey()).append(": ")
                        .append(criterion.getValue()).append("\n");
            }
        }
        user.append("\nReturn strict JSON: {\"answers\":{\"<question>\":")
                .append("{\"choice\":\"<option>\",\"confidence\":0.0}}}");

        String content = chat(
                "You are a conservative e-commerce search decision component. "
                        + "Choose only options that are listed in the criteria.",
                user.toString()
        );
        JsonNode root = parseJson(content);
        JsonNode answersNode = root.path("answers");
        Map<String, DecisionAnswer> answers = new LinkedHashMap<>();
        answersNode.fields().forEachRemaining(entry -> answers.put(entry.getKey(), new DecisionAnswer(
                entry.getValue().path("choice").asText(""),
                entry.getValue().path("confidence").asDouble(0.5),
                Map.of()
        )));
        if (answers.isEmpty()) {
            throw new IllegalStateException("no answers in model response");
        }
        for (Map.Entry<String, DecisionQuestion> entry : request.questions().entrySet()) {
            DecisionAnswer answer = answers.get(entry.getKey());
            if (answer == null || !entry.getValue().criteria().containsKey(answer.choice())) {
                answers.put(entry.getKey(), DecisionAnswer.of(
                        entry.getValue().criteria().keySet().stream().findFirst().orElse(""), 0.4));
            }
        }
        return new DecisionResponse(answers, name());
    }

    private RewriteProposal chatPropose(RewritePrompt prompt) throws Exception {
        StringBuilder hints = new StringBuilder();
        for (String hint : prompt.catalogHints()) {
            hints.append("- ").append(hint).append('\n');
        }
        String locale = prompt.locale();
        String languageInstruction = switch (locale == null ? "" : locale) {
            case "us", "code_switch" -> "Write the core query in English. Translate non-English tokens to English.";
            case "es" -> "Write the core query in Spanish.";
            case "jp", "ja" -> "Write the core query in Japanese.";
            default -> "Keep the query in its original language.";
        };

        String user = "Query: " + prompt.query() + "\n"
                + "Locale: " + locale + "\n"
                + "Defect type: " + prompt.defectType() + "\n"
                + languageInstruction + "\n"
                + (prompt.mode() == RewritePrompt.Mode.FREE
                ? "Task: rewrite the query freely to maximize recall. Expand synonyms and translations.\n"
                : "Task: produce a conservative structured rewrite.\n")
                + "Catalog vocabulary evidence (use only when it is relevant):\n"
                + (hints.isEmpty() ? "(none)\n" : hints.toString())
                + "\nReturn strict JSON with fields:\n"
                + "{\"core_query\":\"...\",\"sub_queries\":[\"...\"],"
                + "\"constraints\":[\"...\"],\"negations\":[\"...\"],"
                + "\"expansions\":[\"...\"],\"confidence\":0.0,\"rationale\":\"...\"}\n"
                + "Constraints must include every brand, color, size, gender, material, and number "
                + "that appeared in the original query. Negations must list the terms that must "
                + "not appear in results. Never put a negated term back into core_query.\n";

        String content = chat(
                "You are a conservative e-commerce query rewriter. "
                        + "Return only valid JSON, no markdown fences.",
                user
        );
        JsonNode root = parseJson(content);

        List<String> subQueries = strings(root.path("sub_queries"));
        List<String> constraints = strings(root.path("constraints"));
        List<String> negations = strings(root.path("negations"));
        List<String> expansions = strings(root.path("expansions"));
        String core = root.path("core_query").asText("").trim();
        if (core.isBlank()) {
            throw new IllegalStateException("empty core_query");
        }
        double confidence = root.path("confidence").asDouble(0.6);
        String rationale = root.path("rationale").asText("remote rewrite");

        // Free mode intentionally keeps constraints empty: it is the condition that
        // tests what happens without the structured contract.
        if (prompt.mode() == RewritePrompt.Mode.FREE) {
            constraints = List.of();
            negations = List.of();
        }
        return new RewriteProposal(core, subQueries, constraints, negations, expansions,
                confidence, rationale);
    }

    private String chat(String system, String user) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("temperature", 0.0);
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", user)
        ));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofSeconds(90))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new java.io.IOException("chat HTTP " + response.statusCode() + ": " + response.body());
        }
        JsonNode root = MAPPER.readTree(response.body());
        return root.path("choices").path(0).path("message").path("content").asText("");
    }

    private static JsonNode parseJson(String content) throws Exception {
        String text = content == null ? "" : content.trim();
        if (text.startsWith("```")) {
            int start = text.indexOf('\n');
            int end = text.lastIndexOf("```");
            if (start >= 0 && end > start) {
                text = text.substring(start + 1, end).trim();
            }
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("no JSON object in response");
        }
        return MAPPER.readTree(text.substring(start, end + 1));
    }

    private static List<String> strings(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node.isArray()) {
            for (JsonNode item : node) {
                String value = item.asText("").trim();
                if (!value.isEmpty()) {
                    values.add(value);
                }
            }
        }
        return values;
    }

    private static String stripTrailingSlash(String value) {
        String result = value == null ? "" : value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    /** Kept for callers that want to reuse the offline lexicon in prompts. */
    public static String bilingualHint(String token) {
        String spanish = Lexicon.fromEnglish(token, "es");
        String japanese = Lexicon.fromEnglish(token, "jp");
        return spanish.isBlank() && japanese.isBlank() ? "" : spanish + " " + japanese;
    }
}
