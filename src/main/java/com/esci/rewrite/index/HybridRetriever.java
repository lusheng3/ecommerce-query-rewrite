package com.esci.rewrite.index;

import org.apache.lucene.queryparser.classic.ParseException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Hybrid retrieval: BM25 + hashed char-ngram dense, fused with RRF (k=60).
 *
 * <p>Hard filters run after fusion. If a filter would leave fewer than three
 * results, it is relaxed and the event is recorded; silently returning an empty
 * list would make the rewrite look worse than it is.
 */
public final class HybridRetriever {

    public static final int RRF_K = 60;

    public record SearchResult(
            List<String> productIds,
            int bm25Candidates,
            int denseCandidates,
            boolean filtersRelaxed
    ) {
        public SearchResult {
            productIds = productIds == null ? List.of() : List.copyOf(productIds);
        }
    }

    private final Bm25Index bm25;
    private final DenseIndex dense;
    private final ProductStore store;

    public HybridRetriever(Bm25Index bm25, DenseIndex dense, ProductStore store) {
        this.bm25 = bm25;
        this.dense = dense;
        this.store = store;
    }

    public SearchResult search(String query, int topK, List<String> constraints, List<String> negations) {
        return fuse(List.of(query), topK, constraints, negations);
    }

    public SearchResult fuse(List<String> queries, int topK, List<String> constraints, List<String> negations) {
        Map<String, Double> fused = new LinkedHashMap<>();
        int bm25Count = 0;
        int denseCount = 0;

        for (String query : queries) {
            if (query == null || query.isBlank()) {
                continue;
            }
            for (Map.Entry<String, Integer> entry : bm25Ranks(query, Math.max(topK * 5, 50)).entrySet()) {
                fused.merge(entry.getKey(), 1.0 / (RRF_K + entry.getValue()), Double::sum);
            }
            for (Map.Entry<String, Integer> entry : denseRanks(query, Math.max(topK * 5, 50)).entrySet()) {
                fused.merge(entry.getKey(), 1.0 / (RRF_K + entry.getValue()), Double::sum);
            }
            bm25Count++;
            denseCount++;
        }

        List<String> ranked = fused.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .toList();

        List<String> filtered = applyFilters(ranked, constraints, negations);
        // Relax filters when they remove more than half of the candidate pool.
        // Sparse catalog metadata otherwise makes a correct rewrite look harmful.
        boolean relaxed = filtered.size() < Math.max(3, ranked.size() / 2) && !ranked.isEmpty();
        if (relaxed) {
            filtered = ranked;
        }
        return new SearchResult(filtered.stream().limit(topK).toList(), bm25Count, denseCount, relaxed);
    }

    private Map<String, Integer> bm25Ranks(String query, int pool) {
        Map<String, Integer> ranks = new LinkedHashMap<>();
        try {
            List<Bm25Index.ScoredDoc> docs = bm25.search(query, pool);
            int rank = 1;
            for (Bm25Index.ScoredDoc doc : docs) {
                ranks.putIfAbsent(doc.productId(), rank++);
            }
        } catch (IOException | ParseException ignored) {
            // A parse failure yields no lexical candidates; dense retrieval can still answer.
        }
        return ranks;
    }

    private Map<String, Integer> denseRanks(String query, int pool) {
        Map<String, Integer> ranks = new LinkedHashMap<>();
        int rank = 1;
        for (DenseIndex.ScoredDoc doc : dense.search(query, pool)) {
            ranks.putIfAbsent(doc.productId(), rank++);
        }
        return ranks;
    }

    /**
     * Hard filters apply only to explicit numeric constraints.
     *
     * <p>Negations are deliberately not used to drop documents. Catalog product
     * text does not reliably encode absence ("特典なし" is a query phrase, not a
     * field), so filtering on the negated noun removes relevant products. The
     * gate still checks negation fidelity; retrieval relies on the rewriter
     * removing the negated term from the search query.
     */
    private List<String> applyFilters(List<String> ranked, List<String> constraints, List<String> negations) {
        if (constraints == null || constraints.isEmpty()) {
            return ranked;
        }
        List<String> kept = new ArrayList<>();
        for (String productId : ranked) {
            String text = store.searchableText(productId);
            boolean allowed = true;
            for (String constraint : constraints) {
                if (!isHardFilterable(constraint)) {
                    continue;
                }
                if (!constraintMatches(text, constraint)) {
                    allowed = false;
                    break;
                }
            }
            if (allowed) {
                kept.add(productId);
            }
        }
        return kept;
    }

    /**
     * Only exclusion-like or exact constraints are hard filters. Colors, genders,
     * and materials are preserved in the query and checked by the gate, but are
     * not used to drop documents: catalog metadata is too sparse for that.
     */
    private static boolean isHardFilterable(String constraint) {
        String normalized = constraint == null ? "" : constraint.trim();
        return !normalized.isEmpty() && normalized.chars().allMatch(Character::isDigit);
    }

    private static boolean constraintMatches(String text, String constraint) {
        String normalized = constraint == null ? "" : constraint.toLowerCase(Locale.ROOT).trim();
        if (normalized.isEmpty()) {
            return true;
        }
        // Numeric constraints are matched literally; text constraints may appear as a substring.
        if (normalized.chars().allMatch(Character::isDigit)) {
            return text.matches(".*\\b" + java.util.regex.Pattern.quote(normalized) + "\\b.*");
        }
        return text.contains(normalized);
    }
}
