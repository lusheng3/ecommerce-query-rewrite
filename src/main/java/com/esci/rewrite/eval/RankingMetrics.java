package com.esci.rewrite.eval;

import com.esci.rewrite.model.EsciLabel;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Ranking metrics over a judged candidate pool.
 *
 * <p>All metrics use the same fixed gain mapping (E=3, S=2, C=1, I=0) so that
 * comparison across methods is a comparison of rankings, not of metric口径.
 */
public final class RankingMetrics {

    private RankingMetrics() {
    }

    /** Fraction of the query's judged relevant items (E/S/C) found in the top-k. */
    public static double recallAtK(List<String> rankedIds, Map<String, EsciLabel> labels, int k) {
        long relevant = labels.values().stream().filter(EsciLabel::isRelevant).count();
        if (relevant == 0) {
            return 0.0;
        }
        long hits = distinctTopK(rankedIds, k).stream()
                .map(labels::get)
                .filter(label -> label != null && label.isRelevant())
                .count();
        return (double) hits / relevant;
    }

    /** Recall restricted to Exact matches; the headline utility metric for rewriting. */
    public static double recallExactAtK(List<String> rankedIds, Map<String, EsciLabel> labels, int k) {
        long exact = labels.values().stream().filter(label -> label == EsciLabel.E).count();
        if (exact == 0) {
            return 0.0;
        }
        long hits = distinctTopK(rankedIds, k).stream()
                .map(labels::get)
                .filter(label -> label == EsciLabel.E)
                .count();
        return (double) hits / exact;
    }

    /** NDCG with graded gains. Ideal ranking is computed over the full judged pool. */
    public static double ndcgAtK(List<String> rankedIds, Map<String, EsciLabel> labels, int k) {
        List<String> topK = distinctTopK(rankedIds, k);
        double dcg = 0.0;
        for (int i = 0; i < topK.size(); i++) {
            EsciLabel label = labels.get(topK.get(i));
            int gain = label == null ? 0 : label.gain();
            dcg += gain / log2(i + 2.0);
        }

        List<Integer> idealGains = labels.values().stream()
                .map(EsciLabel::gain)
                .sorted((a, b) -> Integer.compare(b, a))
                .limit(k)
                .toList();
        double idcg = 0.0;
        for (int i = 0; i < idealGains.size(); i++) {
            idcg += idealGains.get(i) / log2(i + 2.0);
        }
        return idcg == 0.0 ? 0.0 : dcg / idcg;
    }

    /** Mean reciprocal rank of the first Exact item. */
    public static double mrrExact(List<String> rankedIds, Map<String, EsciLabel> labels) {
        List<String> ranked = distinctTopK(rankedIds, rankedIds.size());
        for (int i = 0; i < ranked.size(); i++) {
            if (labels.get(ranked.get(i)) == EsciLabel.E) {
                return 1.0 / (i + 1);
            }
        }
        return 0.0;
    }

    public static Map<String, EsciLabel> index(List<com.esci.rewrite.model.JudgedProduct> judged) {
        Map<String, EsciLabel> labels = new HashMap<>();
        for (com.esci.rewrite.model.JudgedProduct item : judged) {
            labels.put(item.productId(), item.label());
        }
        return labels;
    }

    private static List<String> distinctTopK(List<String> rankedIds, int k) {
        if (rankedIds == null || rankedIds.isEmpty() || k <= 0) {
            return List.of();
        }
        return rankedIds.stream().distinct().limit(k).toList();
    }

    private static double log2(double value) {
        return Math.log(value) / Math.log(2.0);
    }
}
