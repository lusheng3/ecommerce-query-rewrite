package com.esci.rewrite.llm;

import com.esci.rewrite.rewrite.CatalogVocabulary;
import com.esci.rewrite.rewrite.IntentConstraints;
import com.esci.rewrite.rewrite.Lexicon;
import com.esci.rewrite.rewrite.RewriteProposal;
import com.esci.rewrite.rewrite.RewritePrompt;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic offline backend.
 *
 * <p>This is not a model. It is a rule engine that speaks the same protocol as
 * the remote backends, so the pipeline, cache, gate, and evaluation can be
 * exercised without an API key. It is deliberately labelled in every report so
 * results are never presented as LLM results.
 */
public final class OfflineHeuristicGateway implements LlmGateway {

    private static final Set<String> COLORS = Set.of(
            "black", "white", "red", "blue", "green", "yellow", "pink", "purple",
            "grey", "gray", "brown", "orange", "negro", "blanco", "rojo", "azul",
            "verde", "amarillo", "rosa", "morado", "gris", "marron", "黒", "白", "赤", "青", "緑"
    );
    private static final Set<String> GENDERS = Set.of(
            "men", "mens", "women", "womens", "male", "female", "boys", "girls", "kids",
            "hombres", "mujeres", "niños", "niñas", "レディース", "メンズ", "キッズ"
    );
    private static final Set<String> ATTRIBUTES = Set.of(
            "waterproof", "windproof", "impermeable", "transpirable", "wireless", "bluetooth",
            "organic", "leather", "cuero", "cotton", "algodon", "防水", "撥水", "ワイヤレス",
            "有機", "本革", "大きい", "小さい"
    );
    private static final Pattern NUMERIC = Pattern.compile("\\d+(?:[.,]\\d+)?\\s*(?:gb|tb|mb|inch|in|cm|mm|ml|l|oz|kg|g|pack|pcs|件|個|枚|本)?");
    private static final Pattern JP_NEGATION = Pattern.compile("(.{1,20}?)(なし|以外|不要|ない)");

    private final String name;

    public OfflineHeuristicGateway() {
        this("offline-heuristic");
    }

    public OfflineHeuristicGateway(String name) {
        this.name = name;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public DecisionResponse decide(DecisionRequest request) {
        StateView state = StateView.parse(request.state());
        Route route = route(state);

        java.util.LinkedHashMap<String, DecisionAnswer> answers = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, DecisionQuestion> entry : request.questions().entrySet()) {
            String key = entry.getKey();
            DecisionQuestion question = entry.getValue();
            String choice = switch (key) {
                case "route" -> route.name;
                case "ambiguity" -> route == Route.CLARIFY ? "multi" : "single";
                case "rewrite_strength" -> route == Route.KEEP ? "minimal" : "moderate";
                case "risk" -> state.coverage() < 0.4 ? "high" : "low";
                default -> question.criteria().keySet().stream().findFirst().orElse("");
            };
            if (!choice.isEmpty() && !question.criteria().isEmpty() && !question.criteria().containsKey(choice)) {
                choice = question.criteria().keySet().stream().findFirst().orElse(choice);
            }
            answers.put(key, DecisionAnswer.of(choice, route == Route.CLARIFY ? 0.65 : 0.8));
        }
        return new DecisionResponse(answers, name);
    }

    @Override
    public RewriteProposal propose(RewritePrompt prompt) {
        return prompt.mode() == RewritePrompt.Mode.FREE
                ? freeRewrite(prompt)
                : structuredRewrite(prompt);
    }

    private RewriteProposal freeRewrite(RewritePrompt prompt) {
        List<String> raw = CatalogVocabulary.splitRaw(prompt.query());
        LinkedHashSet<String> expanded = new LinkedHashSet<>();
        for (String token : raw) {
            String normalized = normalizeForRetrieval(token, prompt.locale());
            expanded.add(normalized);
            for (String synonym : Lexicon.synonymsOf(normalized)) {
                expanded.add(synonym);
            }
            if ("us".equalsIgnoreCase(prompt.locale()) || "code_switch".equalsIgnoreCase(prompt.locale())) {
                String spanish = Lexicon.fromEnglish(normalized, "es");
                if (!spanish.isBlank()) {
                    expanded.add(spanish);
                }
                String japanese = Lexicon.fromEnglish(normalized, "jp");
                if (!japanese.isBlank()) {
                    expanded.add(japanese);
                }
            }
        }
        String core = String.join(" ", expanded.stream().limit(12).toList());
        return new RewriteProposal(core, List.of(), List.of(), List.of(),
                new ArrayList<>(expanded), 0.55, "free rewrite: normalize + broad expansion");
    }

    private RewriteProposal structuredRewrite(RewritePrompt prompt) {
        List<String> raw = CatalogVocabulary.splitRaw(prompt.query());
        boolean englishCatalog = "us".equalsIgnoreCase(prompt.locale())
                || "code_switch".equalsIgnoreCase(prompt.locale());

        List<String> coreTokens = new ArrayList<>();
        for (String token : raw) {
            if (!IntentConstraints.japaneseNegationStem(token).isEmpty()) {
                // The negated noun must not stay in the retrieval query.
                continue;
            }
            String normalized = englishCatalog ? normalizeForRetrieval(token, prompt.locale()) : token;
            coreTokens.add(normalized);
        }

        List<String> constraints = IntentConstraints.extract(prompt.query()).hard();
        List<String> negations = IntentConstraints.extract(prompt.query()).negations();
        coreTokens.removeAll(negations);
        // Drop the negation cue as well: a bare "sin" adds noise to BM25 and does
        // not express the constraint once the negated noun is gone.
        coreTokens.removeAll(List.of("no", "not", "without", "non", "sin"));

        java.util.LinkedHashSet<String> expansions = new java.util.LinkedHashSet<>();
        if (!prompt.catalogHints().isEmpty()) {
            for (String hint : prompt.catalogHints()) {
                boolean carriesNegation = !IntentConstraints.japaneseNegationStem(hint).isEmpty();
                if (!carriesNegation && !coreTokens.contains(hint)
                        && !constraints.contains(hint) && !negations.contains(hint)) {
                    expansions.add(hint);
                }
            }
        } else {
            for (String token : coreTokens) {
                for (String synonym : Lexicon.synonymsOf(token)) {
                    if (!coreTokens.contains(synonym) && !negations.contains(synonym) && expansions.size() < 4) {
                        expansions.add(synonym);
                    }
                }
            }
        }

        String core = String.join(" ", coreTokens).trim();
        if (core.isBlank()) {
            core = prompt.query();
        }

        List<String> subQueries = new ArrayList<>();
        int tokenCount = CatalogVocabulary.contentTokens(core).size();
        boolean ambiguous = tokenCount <= 2 || "short".equalsIgnoreCase(prompt.defectType());
        if (ambiguous) {
            for (String modifier : genderModifiers(prompt.locale())) {
                subQueries.add(core + " " + modifier);
            }
        }

        double confidence = 0.72;
        if (!prompt.catalogHints().isEmpty()) {
            confidence = 0.84;
        } else if (constraints.isEmpty()) {
            confidence = 0.68;
        }

        return new RewriteProposal(core, subQueries, constraints, negations,
                new ArrayList<>(expansions), confidence,
                "structured rewrite: constraints extracted, vocabulary corrected");
    }

    private static List<String> extractConstraints(String query, List<String> raw) {
        LinkedHashSet<String> constraints = new LinkedHashSet<>();
        String lower = query.toLowerCase(Locale.ROOT);
        for (String token : raw) {
            if (COLORS.contains(token) || GENDERS.contains(token) || ATTRIBUTES.contains(token)) {
                constraints.add(token);
            }
        }
        Matcher numeric = NUMERIC.matcher(lower);
        while (numeric.find()) {
            String value = numeric.group().trim();
            if (!value.isEmpty()) {
                constraints.add(value);
            }
        }
        return new ArrayList<>(constraints);
    }

    private static List<String> extractNegations(String query, List<String> raw) {
        LinkedHashSet<String> negations = new LinkedHashSet<>();
        for (int i = 0; i < raw.size() - 1; i++) {
            String token = raw.get(i);
            if (Set.of("no", "not", "without", "non", "sin").contains(token)) {
                String next = raw.get(i + 1);
                if (!Set.of("the", "a", "an", "de", "la", "el").contains(next)) {
                    negations.add(next);
                }
            }
        }
        Matcher jp = JP_NEGATION.matcher(query);
        while (jp.find()) {
            String captured = jp.group(1).trim();
            List<String> tokens = CatalogVocabulary.splitRaw(captured);
            if (!tokens.isEmpty()) {
                negations.add(tokens.get(tokens.size() - 1));
            }
        }
        return new ArrayList<>(negations);
    }

    private static String normalizeForRetrieval(String token, String locale) {
        if (!"us".equalsIgnoreCase(locale) && !"code_switch".equalsIgnoreCase(locale)) {
            return token;
        }
        String translated = Lexicon.toEnglish(token, "jp");
        if (!translated.equals(token)) {
            return translated;
        }
        translated = Lexicon.toEnglish(token, "es");
        return translated;
    }

    private static List<String> genderModifiers(String locale) {
        if ("es".equalsIgnoreCase(locale)) {
            return List.of("hombres", "mujeres");
        }
        if ("jp".equalsIgnoreCase(locale) || "ja".equalsIgnoreCase(locale)) {
            return List.of("メンズ", "レディース");
        }
        return List.of("men", "women");
    }

    private Route route(StateView state) {
        String defect = state.defect().toLowerCase(Locale.ROOT);
        List<String> tokens = CatalogVocabulary.contentTokens(state.query());
        boolean needsRewrite = defect.contains("typo")
                || defect.contains("short")
                || defect.contains("code")
                || defect.contains("constrained")
                || state.coverage() < 0.4;
        if (needsRewrite && tokens.size() <= 2 && defect.contains("short")) {
            return Route.CLARIFY;
        }
        return needsRewrite ? Route.REWRITE : Route.KEEP;
    }

    private enum Route {
        KEEP("keep"),
        REWRITE("rewrite"),
        CLARIFY("clarify");

        private final String name;

        Route(String name) {
            this.name = name;
        }
    }

    /** Minimal parser for the newline key=value state format used by the pipeline. */
    public record StateView(String query, String locale, String defect, double coverage) {

        public static StateView parse(String state) {
            String query = "";
            String locale = "";
            String defect = "";
            double coverage = 1.0;
            for (String line : (state == null ? "" : state).split("\\R")) {
                int idx = line.indexOf('=');
                if (idx <= 0) {
                    continue;
                }
                String key = line.substring(0, idx).trim();
                String value = line.substring(idx + 1).trim();
                switch (key) {
                    case "query" -> query = value;
                    case "locale" -> locale = value;
                    case "defect" -> defect = value;
                    case "coverage" -> {
                        try {
                            coverage = Double.parseDouble(value);
                        } catch (NumberFormatException ignored) {
                            coverage = 1.0;
                        }
                    }
                    default -> {
                    }
                }
            }
            return new StateView(query, locale, defect, coverage);
        }
    }
}
