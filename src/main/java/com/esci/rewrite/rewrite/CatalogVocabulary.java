package com.esci.rewrite.rewrite;

import com.esci.rewrite.model.ProductDoc;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Catalog vocabulary used as the RAG grounding signal.
 *
 * <p>RAG here does not mean a vector database. It means: before rewriting, look
 * up what words the product catalog actually contains, so the rewrite cannot
 * invent vocabulary that will never match. That is the cheapest useful form of
 * retrieval-augmented generation for this task, and it is fully offline.
 */
public final class CatalogVocabulary {

    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}]+(?:[.,][\\p{N}]+)*");
    private static final Set<String> STOPWORDS = Set.of(
            "the", "a", "an", "and", "or", "for", "with", "of", "to", "in", "on", "by",
            "de", "la", "el", "los", "las", "y", "para", "con", "del", "un", "una",
            "no", "sin", "por", "en", "al", "se", "que"
    );
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz";
    private static final String ACCENTS = "áéíóúüñàèìòùâêîôûäëïöç";

    private final String locale;
    private final Set<String> terms;
    private final Set<String> brandTerms;
    private final Map<String, Integer> documentFrequency;
    private final List<String> topTerms;
    private final Map<String, String> foldedToSurface;

    private CatalogVocabulary(
            String locale,
            Set<String> terms,
            Set<String> brandTerms,
            Map<String, Integer> documentFrequency,
            List<String> topTerms,
            Map<String, String> foldedToSurface
    ) {
        this.locale = locale;
        this.terms = terms;
        this.brandTerms = brandTerms;
        this.documentFrequency = documentFrequency;
        this.topTerms = topTerms;
        this.foldedToSurface = foldedToSurface;
    }

    public static CatalogVocabulary build(String locale, List<ProductDoc> products) {
        Set<String> terms = new HashSet<>();
        Set<String> brandTerms = new HashSet<>();
        Map<String, Integer> df = new HashMap<>();
        Map<String, String> folded = new HashMap<>();

        for (ProductDoc product : products) {
            Set<String> seen = new LinkedHashSet<>();
            seen.addAll(tokenize(product.title()));
            seen.addAll(tokenize(product.brand()));
            for (String token : seen) {
                if (isStopword(token) || token.length() < 2) {
                    continue;
                }
                terms.add(token);
                df.merge(token, 1, Integer::sum);
                folded.putIfAbsent(fold(token), token);
            }
            for (String token : tokenize(product.brand())) {
                if (token.length() >= 3 && !isStopword(token)) {
                    brandTerms.add(token);
                }
            }
        }

        List<String> top = df.entrySet().stream()
                .filter(entry -> entry.getValue() >= 2)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(4000)
                .map(Map.Entry::getKey)
                .toList();

        return new CatalogVocabulary(locale, terms, brandTerms, df, top, folded);
    }

    public String locale() {
        return locale;
    }

    public boolean isBrand(String token) {
        return brandTerms.contains(normalize(token));
    }

    public int size() {
        return terms.size();
    }

    public boolean contains(String token) {
        return terms.contains(normalize(token));
    }

    public List<String> topTerms(int max) {
        return topTerms.stream().limit(max).toList();
    }

    /** Fraction of content tokens that the catalog knows. Used as the resource proxy. */
    public double coverage(String query) {
        List<String> tokens = contentTokens(query);
        if (tokens.isEmpty()) {
            return 0.0;
        }
        long known = tokens.stream().filter(this::contains).count();
        return (double) known / tokens.size();
    }

    /**
     * Vocabulary evidence for the rewrite model, limited to plausible matches.
     *
     * <p>Hints are built from real query tokens, not from the CJK bigram
     * expansion used by the analyzer. Passing analyzer fragments back as hints
     * would inject meaningless substrings into the rewritten query.
     */
    public List<String> hintsFor(String query, int max) {
        LinkedHashSet<String> hints = new LinkedHashSet<>();
        for (String token : splitRaw(query)) {
            String normalized = normalize(token);
            if (normalized.length() < 2 || isStopword(normalized)) {
                continue;
            }
            if (terms.contains(normalized)) {
                hints.add(normalized);
            } else {
                String corrected = correct(normalized);
                if (!corrected.equals(normalized) && contains(corrected)) {
                    hints.add(corrected);
                }
            }
            if (hints.size() >= max) {
                break;
            }
        }
        return new ArrayList<>(hints);
    }

    /**
     * Norvig-style one-edit correction restricted to the catalog vocabulary.
     * Returns the input unchanged when no catalog term is close enough.
     */
    public String correct(String rawToken) {
        String token = normalize(rawToken);
        if (token.isEmpty() || terms.contains(token) || brandTerms.contains(token)
                || isStopword(token) || hasCjk(token) || token.length() < 3) {
            return token;
        }
        Set<String> candidates = new LinkedHashSet<>();
        candidates.addAll(edits(token));
        for (String candidate : candidates) {
            if (terms.contains(candidate)) {
                return candidate;
            }
        }
        return token;
    }

    /** Translate a code-switched query to English using the offline lexicon. */
    public String translateToEnglish(String query) {
        List<String> out = new ArrayList<>();
        for (String token : splitRaw(query)) {
            String translated = Lexicon.toEnglish(token, locale);
            out.add(translated.isBlank() ? token : translated);
        }
        return String.join(" ", out);
    }

    public static List<String> contentTokens(String text) {
        List<String> tokens = new ArrayList<>();
        for (String token : tokenize(text)) {
            if (!isStopword(token) && token.length() >= 2) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    public static List<String> splitRaw(String text) {
        List<String> tokens = new ArrayList<>();
        Matcher matcher = TOKEN.matcher(text == null ? "" : text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        return tokens;
    }

    public static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        Matcher matcher = TOKEN.matcher(text == null ? "" : text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String segment = matcher.group();
            if (hasCjk(segment)) {
                if (segment.length() <= 4) {
                    tokens.add(segment);
                }
                for (int i = 0; i + 2 <= segment.length(); i++) {
                    tokens.add(segment.substring(i, i + 2));
                }
            } else {
                tokens.add(segment);
            }
        }
        return tokens;
    }

    public static boolean hasCjk(String text) {
        if (text == null) {
            return false;
        }
        return text.codePoints().anyMatch(codePoint -> {
            Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
            return script == Character.UnicodeScript.HAN
                    || script == Character.UnicodeScript.HIRAGANA
                    || script == Character.UnicodeScript.KATAKANA;
        });
    }

    private static boolean isStopword(String token) {
        return STOPWORDS.contains(token);
    }

    private static String normalize(String token) {
        return token == null ? "" : token.trim().toLowerCase(Locale.ROOT);
    }

    private static String fold(String token) {
        String normalized = Normalizer.normalize(token, Normalizer.Form.NFD);
        return normalized.replaceAll("\\p{M}", "");
    }

    private static Set<String> edits(String word) {
        Set<String> result = new LinkedHashSet<>();
        String alphabet = ALPHABET + ACCENTS;
        for (int i = 0; i < word.length(); i++) {
            result.add(word.substring(0, i) + word.substring(i + 1));
        }
        for (int i = 0; i < word.length() - 1; i++) {
            result.add(word.substring(0, i) + word.charAt(i + 1) + word.charAt(i) + word.substring(i + 2));
        }
        for (int i = 0; i < word.length(); i++) {
            for (int j = 0; j < alphabet.length(); j++) {
                result.add(word.substring(0, i) + alphabet.charAt(j) + word.substring(i + 1));
            }
        }
        for (int i = 0; i <= word.length(); i++) {
            for (int j = 0; j < alphabet.length(); j++) {
                result.add(word.substring(0, i) + alphabet.charAt(j) + word.substring(i));
            }
        }
        return result;
    }
}
