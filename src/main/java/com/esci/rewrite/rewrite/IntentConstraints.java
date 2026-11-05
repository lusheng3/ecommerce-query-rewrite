package com.esci.rewrite.rewrite;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts the parts of a query that a rewrite must not lose.
 *
 * <p>This extractor is independent of any rewriter. That matters for fidelity:
 * the rewriter cannot grade its own homework by claiming it preserved the
 * constraints it happened to emit.
 */
public final class IntentConstraints {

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
            "有機", "本革"
    );
    private static final Pattern NUMERIC = Pattern.compile(
            "\\b\\d+(?:[.,]\\d+)?\\s*(?:gb|tb|mb|inch|in|cm|mm|ml|l|oz|kg|g|pack|pcs|件|個|枚|本)?\\b"
    );
    private static final Pattern JP_NEGATION = Pattern.compile(
            "([\\p{L}\\p{N}\\u30fc]{1,12})(?:なし|以外|不要|ない)"
    );
    private static final Set<String> NEGATION_CUES = Set.of("no", "not", "without", "non", "sin");

    private IntentConstraints() {
    }

    public record Extracted(List<String> hard, List<String> negations) {
        public Extracted {
            hard = hard == null ? List.of() : List.copyOf(hard);
            negations = negations == null ? List.of() : List.copyOf(negations);
        }

        public boolean isEmpty() {
            return hard.isEmpty() && negations.isEmpty();
        }
    }

    public static Extracted extract(String query) {
        List<String> raw = CatalogVocabulary.splitRaw(query);
        String lower = query == null ? "" : query.toLowerCase(Locale.ROOT);

        LinkedHashSet<String> hard = new LinkedHashSet<>();
        for (String token : raw) {
            if (COLORS.contains(token) || GENDERS.contains(token) || ATTRIBUTES.contains(token)) {
                hard.add(token);
            }
        }
        Matcher numeric = NUMERIC.matcher(lower);
        while (numeric.find()) {
            String value = numeric.group().trim();
            if (!value.isEmpty()) {
                hard.add(value);
            }
        }

        LinkedHashSet<String> negations = new LinkedHashSet<>();
        for (int i = 0; i < raw.size() - 1; i++) {
            if (NEGATION_CUES.contains(raw.get(i))) {
                String next = raw.get(i + 1);
                if (!Set.of("the", "a", "an", "de", "la", "el", "los", "las").contains(next)) {
                    negations.add(next);
                }
            }
        }
        Matcher jp = JP_NEGATION.matcher(query == null ? "" : query);
        while (jp.find()) {
            String stem = jp.group(1).trim();
            if (!stem.isEmpty()) {
                negations.add(stem);
            }
        }

        return new Extracted(new ArrayList<>(hard), new ArrayList<>(negations));
    }

    /** Returns the noun in a Japanese negated compound ({@code 防水なし}), else empty. */
    public static String japaneseNegationStem(String token) {
        if (token == null) {
            return "";
        }
        for (String suffix : List.of("なし", "以外", "不要", "ない")) {
            if (token.endsWith(suffix) && token.length() > suffix.length()) {
                return token.substring(0, token.length() - suffix.length());
            }
        }
        return "";
    }
}
