package com.esci.rewrite.rewrite;

import java.util.List;

/**
 * Structured rewrite proposal shared by every method.
 *
 * <p>The point of the schema is that fidelity can be checked mechanically:
 * constraints and negations are explicit fields, not buried in prose. A free
 * rewrite can leave them empty, which is exactly what the gate is meant to
 * catch.
 */
public record RewriteProposal(
        String coreQuery,
        List<String> subQueries,
        List<String> constraints,
        List<String> negations,
        List<String> expansions,
        double confidence,
        String rationale
) {
    public RewriteProposal {
        coreQuery = coreQuery == null ? "" : coreQuery.trim();
        subQueries = subQueries == null ? List.of() : List.copyOf(subQueries);
        constraints = constraints == null ? List.of() : List.copyOf(constraints);
        negations = negations == null ? List.of() : List.copyOf(negations);
        expansions = expansions == null ? List.of() : List.copyOf(expansions);
        confidence = Double.isNaN(confidence) ? 0.0 : Math.max(0.0, Math.min(1.0, confidence));
        rationale = rationale == null ? "" : rationale;
    }

    public boolean isEmpty() {
        return coreQuery.isBlank();
    }

    public static RewriteProposal identity(String query) {
        return new RewriteProposal(query, List.of(), List.of(), List.of(), List.of(), 1.0, "no rewrite");
    }
}
