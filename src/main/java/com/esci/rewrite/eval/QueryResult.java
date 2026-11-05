package com.esci.rewrite.eval;

import com.esci.rewrite.model.EsciLabel;

import java.util.List;
import java.util.Map;

/**
 * One row of the per-query result table.
 */
public record QueryResult(
        String variantId,
        String queryId,
        String group,
        String defect,
        String method,
        String originalQuery,
        String rewrittenQuery,
        String level,
        boolean accepted,
        boolean clarification,
        String failures,
        double recall,
        double recallExact,
        double ndcg,
        double mrr,
        Map<EsciLabel, Integer> topLabels,
        List<EsciLabel> slotLabels,
        List<String> productIds,
        double cpr,
        double entailment,
        double coverage,
        double latencyMillis,
        String backend,
        int catalogTerms
) {
    public QueryResult {
        topLabels = topLabels == null ? Map.of() : Map.copyOf(topLabels);
        slotLabels = slotLabels == null ? List.of() : List.copyOf(slotLabels);
        productIds = productIds == null ? List.of() : List.copyOf(productIds);
        failures = failures == null ? "" : failures;
    }

    public int topCount(EsciLabel label) {
        return topLabels.getOrDefault(label, 0);
    }
}
