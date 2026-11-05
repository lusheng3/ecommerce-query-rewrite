package com.esci.rewrite.data;

import com.esci.rewrite.model.EsciLabel;
import com.esci.rewrite.model.ProductDoc;
import com.esci.rewrite.model.QueryCase;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Produces a markdown "data health" report before any modeling work.
 *
 * <p>The purpose is to falsify assumptions early: label sparsity, per-query
 * judgment counts, and whether query and catalog languages actually differ.
 */
public final class DataHealthCheck {

    private DataHealthCheck() {
    }

    public static String buildReport(List<QueryCase> queries, List<ProductDoc> products, String generatedAt) {
        Map<String, List<QueryCase>> byLocale = new TreeMap<>();
        for (QueryCase query : queries) {
            String locale = query.locale().isBlank() ? "unknown" : query.locale();
            byLocale.computeIfAbsent(locale, key -> new ArrayList<>()).add(query);
        }

        Map<String, List<ProductDoc>> productsByLocale = new TreeMap<>();
        for (ProductDoc product : products) {
            String locale = product.locale().isBlank() ? "unknown" : product.locale();
            productsByLocale.computeIfAbsent(locale, key -> new ArrayList<>()).add(product);
        }

        StringBuilder md = new StringBuilder();
        md.append("# Data Health Report\n\n");
        md.append("Generated: ").append(generatedAt).append("\n\n");
        md.append("This report is generated **before** modeling. It exists to check whether the\n");
        md.append("planned experiments are supported by the data, especially the multilingual claims.\n\n");

        md.append("## 1. Query groups\n\n");
        md.append("| Locale | Queries | Judgments | E | S | C | I | E% | Avg judged/query | Median judged | Avg tokens | Latin% | CJK% | Digit% |\n");
        md.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");

        List<String> warnings = new ArrayList<>();
        long totalQueries = 0;
        long totalJudgments = 0;

        for (Map.Entry<String, List<QueryCase>> entry : byLocale.entrySet()) {
            String locale = entry.getKey();
            List<QueryCase> group = entry.getValue();
            totalQueries += group.size();

            long judgments = 0;
            long e = 0;
            long s = 0;
            long c = 0;
            long i = 0;
            long latin = 0;
            long cjk = 0;
            long digit = 0;
            long tokens = 0;
            List<Integer> judgedCounts = new ArrayList<>();

            for (QueryCase query : group) {
                judgments += query.judged().size();
                judgedCounts.add(query.judged().size());
                e += query.count(EsciLabel.E);
                s += query.count(EsciLabel.S);
                c += query.count(EsciLabel.C);
                i += query.count(EsciLabel.I);
                String text = query.query();
                if (hasLatin(text)) {
                    latin++;
                }
                if (hasCjk(text)) {
                    cjk++;
                }
                if (text.codePoints().anyMatch(Character::isDigit)) {
                    digit++;
                }
                tokens += tokenCount(text);
            }
            totalJudgments += judgments;

            double ePct = judgments == 0 ? 0 : 100.0 * e / judgments;
            md.append(String.format(Locale.ROOT,
                    "| %s | %d | %d | %d | %d | %d | %d | %.1f%% | %.1f | %d | %.1f | %.0f%% | %.0f%% | %.0f%% |%n",
                    locale, group.size(), judgments, e, s, c, i, ePct,
                    avg(judgedCounts), median(judgedCounts), (double) tokens / group.size(),
                    100.0 * latin / group.size(), 100.0 * cjk / group.size(), 100.0 * digit / group.size()));

            if (group.size() < 100) {
                warnings.add(locale + ": only " + group.size() + " queries sampled (target for Tier B is 100).");
            }
            if (ePct < 5.0) {
                warnings.add(locale + String.format(Locale.ROOT,
                        ": Exact label is only %.1f%% of judgments; per-query E denominators will be small.", ePct));
            }
            if (cjk > 0 && latin == group.size()) {
                warnings.add(locale + ": every query contains Latin characters; check for mixed-script construction.");
            }
        }

        md.append(String.format(Locale.ROOT,
                "| **all** | **%d** | **%d** | | | | | | | | | | | |%n%n",
                totalQueries, totalJudgments));

        md.append("## 2. Catalog\n\n");
        if (products.isEmpty()) {
            md.append("_Catalog file not found; catalog statistics skipped._\n\n");
        } else {
            md.append("| Catalog locale | Products | Titles with Latin | Titles with CJK | Avg title tokens |\n");
            md.append("|---|---:|---:|---:|---:|\n");
            for (Map.Entry<String, List<ProductDoc>> entry : productsByLocale.entrySet()) {
                List<ProductDoc> group = entry.getValue();
                long latin = group.stream().filter(p -> hasLatin(p.title())).count();
                long cjk = group.stream().filter(p -> hasCjk(p.title())).count();
                double avgTokens = group.stream().mapToInt(p -> tokenCount(p.title())).average().orElse(0);
                md.append(String.format(Locale.ROOT,
                        "| %s | %d | %.0f%% | %.0f%% | %.1f |%n",
                        entry.getKey(), group.size(),
                        100.0 * latin / group.size(), 100.0 * cjk / group.size(), avgTokens));
            }
            md.append("\n");
        }

        md.append("## 3. Checks and warnings\n\n");
        if (warnings.isEmpty()) {
            md.append("- No blocking issues detected.\n");
        } else {
            for (String warning : warnings) {
                md.append("- ").append(warning).append('\n');
            }
        }

        md.append("\n## 4. How to read this\n\n");
        md.append("- **E%** drives the stability of `Recall_E`. If E is sparse, report confidence intervals and denominators.\n");
        md.append("- **Latin% / CJK%** indicate script mixing. A locale with high CJK% but a Latin-only catalog is a\n");
        md.append("  **cross-lingual retrieval** setting, not a \"low-resource language\" setting. The report must say so.\n");
        md.append("- **Avg judged/query** bounds how many E items a single query can contribute; small pools make\n");
        md.append("  single-query wins and losses swing the mean.\n");
        md.append("- Queries are tokenized by whitespace here, so Japanese token counts are understated.\n");

        return md.toString();
    }

    private static double avg(List<Integer> values) {
        return values.stream().mapToInt(Integer::intValue).average().orElse(0);
    }

    private static int median(List<Integer> values) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Integer> sorted = new ArrayList<>(values);
        sorted.sort(Integer::compareTo);
        return sorted.get(sorted.size() / 2);
    }

    private static int tokenCount(String text) {
        String trimmed = text == null ? "" : text.trim();
        return trimmed.isEmpty() ? 0 : trimmed.split("\\s+").length;
    }

    private static boolean hasLatin(String text) {
        if (text == null) {
            return false;
        }
        return text.codePoints().anyMatch(cp ->
                (cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z'));
    }

    private static boolean hasCjk(String text) {
        if (text == null) {
            return false;
        }
        return text.codePoints().anyMatch(cp -> {
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            return script == Character.UnicodeScript.HAN
                    || script == Character.UnicodeScript.HIRAGANA
                    || script == Character.UnicodeScript.KATAKANA;
        });
    }

    public static Map<String, Long> labelCounts(List<QueryCase> queries) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (EsciLabel label : EsciLabel.values()) {
            counts.put(label.name(), queries.stream().mapToLong(q -> q.count(label)).sum());
        }
        return counts;
    }
}
