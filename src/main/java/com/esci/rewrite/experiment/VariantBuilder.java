package com.esci.rewrite.experiment;

import com.esci.rewrite.model.QueryCase;
import com.esci.rewrite.model.QueryVariant;
import com.esci.rewrite.rewrite.CatalogVocabulary;
import com.esci.rewrite.rewrite.IntentConstraints;
import com.esci.rewrite.rewrite.Lexicon;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Builds the evaluation groups.
 *
 * <p>Natural ESCI queries do not carry noise labels, so two defect types are
 * synthesized while keeping the original judgments:
 * <ul>
 *   <li><b>typo</b>: one character edit in a content word</li>
 *   <li><b>code-switch</b>: one English content word replaced by its Spanish or
 *       Japanese translation</li>
 * </ul>
 * Both preserve the shopping intent, which is the precondition for reusing the
 * ESCI judgments. The report states this construction and does not claim the
 * typos are natural.
 */
public final class VariantBuilder {

    public static final int PER_LOCALE = 100;
    public static final int CODE_SWITCH = 70;

    private final Random random;
    private final List<String> warnings = new ArrayList<>();
    private int counter = 0;

    public VariantBuilder(long seed) {
        this.random = new Random(seed);
    }

    public List<String> warnings() {
        return List.copyOf(warnings);
    }

    public List<QueryVariant> build(List<QueryCase> queries) {
        Map<String, List<QueryCase>> byLocale = new LinkedHashMap<>();
        for (QueryCase query : queries) {
            String locale = normalizeLocale(query.locale());
            byLocale.computeIfAbsent(locale, key -> new ArrayList<>()).add(query);
        }

        List<QueryVariant> variants = new ArrayList<>();
        for (Map.Entry<String, List<QueryCase>> entry : byLocale.entrySet()) {
            String locale = entry.getKey();
            if (!List.of("us", "es", "jp").contains(locale)) {
                continue;
            }
            variants.addAll(buildLocale(locale, entry.getValue()));
        }

        List<QueryCase> us = byLocale.getOrDefault("us", List.of());
        variants.addAll(buildCodeSwitch(us));
        return variants;
    }

    private List<QueryVariant> buildLocale(String locale, List<QueryCase> pool) {
        List<QueryCase> shortPool = new ArrayList<>();
        List<QueryCase> constrainedPool = new ArrayList<>();
        List<QueryCase> otherPool = new ArrayList<>();

        for (QueryCase query : pool) {
            if (contentTokenCount(query.query()) <= 2) {
                shortPool.add(query);
            } else if (!IntentConstraints.extract(query.query()).isEmpty()) {
                constrainedPool.add(query);
            } else {
                otherPool.add(query);
            }
        }

        List<QueryVariant> out = new ArrayList<>();
        List<QueryCase> used = new ArrayList<>();

        // 25 short queries
        out.addAll(take(locale, "short", shuffle(shortPool), 25, used));
        // 25 constrained queries
        out.addAll(take(locale, "constrained", shuffle(constrainedPool), 25, used));
        // 25 synthesized typos from what is left
        List<QueryCase> typoSource = remaining(otherPool, used);
        if (typoSource.size() < 25) {
            typoSource = remaining(pool, used);
        }
        int index = 0;
        for (QueryCase query : shuffle(typoSource)) {
            if (index >= 25) {
                break;
            }
            String typo = makeTypo(query.query());
            if (typo.equals(query.query())) {
                continue;
            }
            out.add(variant(locale, "typo", query, typo));
            used.add(query);
            index++;
        }
        // 25 clean queries
        List<QueryCase> cleanSource = remaining(otherPool, used);
        if (cleanSource.size() < 25) {
            cleanSource = remaining(pool, used);
        }
        out.addAll(take(locale, "clean", shuffle(cleanSource), 25, used));

        // fill if a class was scarce
        if (out.size() < PER_LOCALE) {
            warnings.add(locale + ": only " + out.size() + "/" + PER_LOCALE
                    + " variants available before fallback fill");
            for (QueryCase query : shuffle(remaining(pool, used))) {
                if (out.size() >= PER_LOCALE) {
                    break;
                }
                out.add(variant(locale, "clean", query, query.query()));
                used.add(query);
            }
        }
        return out;
    }

    private List<QueryVariant> buildCodeSwitch(List<QueryCase> pool) {
        List<QueryVariant> out = new ArrayList<>();
        List<QueryCase> source = remaining(pool, List.of());
        int index = 0;
        for (QueryCase query : shuffle(source)) {
            if (out.size() >= CODE_SWITCH) {
                break;
            }
            String mixed = mix(query.query(), index++);
            if (mixed.equals(query.query())) {
                continue;
            }
            out.add(new QueryVariant(
                    "cs-" + String.format(Locale.ROOT, "%04d", out.size() + 1),
                    query.queryId(),
                    mixed,
                    "us",
                    "code_switch",
                    "code_switch",
                    query.judged()
            ));
        }
        if (out.size() < CODE_SWITCH) {
            warnings.add("code_switch: only " + out.size() + "/" + CODE_SWITCH + " variants constructed");
        }
        return out;
    }

    private List<QueryVariant> take(
            String locale,
            String defect,
            List<QueryCase> source,
            int count,
            List<QueryCase> used
    ) {
        List<QueryVariant> out = new ArrayList<>();
        for (QueryCase query : source) {
            if (out.size() >= count) {
                break;
            }
            if (used.contains(query)) {
                continue;
            }
            out.add(variant(locale, defect, query, query.query()));
            used.add(query);
        }
        return out;
    }

    private QueryVariant variant(String locale, String defect, QueryCase query, String text) {
        return new QueryVariant(
                locale + "-" + String.format(Locale.ROOT, "%04d", ++counter),
                query.queryId(),
                text,
                locale,
                locale,
                defect,
                query.judged()
        );
    }

    private String makeTypo(String text) {
        List<String> words = CatalogVocabulary.splitRaw(text);
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            if (words.get(i).length() >= 4 && words.get(i).chars().allMatch(Character::isLetter)) {
                candidates.add(i);
            }
        }
        if (candidates.isEmpty()) {
            return text;
        }
        int wordIndex = candidates.get(random.nextInt(candidates.size()));
        String word = words.get(wordIndex);
        int mode = random.nextInt(3);
        int position = 1 + random.nextInt(Math.max(1, word.length() - 2));
        String mutated;
        switch (mode) {
            case 0 -> mutated = word.substring(0, position) + word.substring(position + 1);
            case 1 -> {
                if (position + 1 >= word.length()) {
                    mutated = word.substring(0, position) + word.substring(position + 1);
                } else {
                    mutated = word.substring(0, position)
                            + word.charAt(position + 1)
                            + word.charAt(position)
                            + word.substring(position + 2);
                }
            }
            default -> mutated = word.substring(0, position)
                    + (char) ('a' + random.nextInt(26))
                    + word.substring(position + 1);
        }
        if (mutated.isBlank() || mutated.equals(word)) {
            return text;
        }
        words.set(wordIndex, mutated);
        return String.join(" ", words);
    }

    private String mix(String text, int index) {
        List<String> words = CatalogVocabulary.splitRaw(text);
        String targetLocale = index % 2 == 0 ? "jp" : "es";
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            if (!Lexicon.fromEnglish(words.get(i), targetLocale).isBlank()) {
                candidates.add(i);
            }
        }
        if (!candidates.isEmpty()) {
            int position = candidates.get(random.nextInt(candidates.size()));
            String replacement = Lexicon.fromEnglish(words.get(position), targetLocale);
            words.set(position, replacement);
            return String.join(" ", words);
        }
        // No lexical hit: append one foreign commerce noun, keeping the original query intact.
        List<String> foreign = Lexicon.foreignTerms(targetLocale);
        if (foreign.isEmpty()) {
            return text;
        }
        String term = foreign.get(random.nextInt(foreign.size()));
        return text + " " + term;
    }

    private List<QueryCase> shuffle(List<QueryCase> source) {
        List<QueryCase> copy = new ArrayList<>(source);
        java.util.Collections.shuffle(copy, random);
        return copy;
    }

    private static List<QueryCase> remaining(List<QueryCase> pool, List<QueryCase> used) {
        List<QueryCase> out = new ArrayList<>();
        for (QueryCase query : pool) {
            if (!used.contains(query)) {
                out.add(query);
            }
        }
        return out;
    }

    private static int contentTokenCount(String query) {
        return CatalogVocabulary.splitRaw(query).size();
    }

    private static String normalizeLocale(String locale) {
        String normalized = locale == null ? "" : locale.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "en", "us", "en_us" -> "us";
            case "jp", "ja", "ja_jp" -> "jp";
            case "es", "es_es" -> "es";
            default -> normalized;
        };
    }
}
