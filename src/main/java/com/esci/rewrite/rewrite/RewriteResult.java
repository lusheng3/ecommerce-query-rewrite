package com.esci.rewrite.rewrite;

/**
 * Uniform output of every method.
 */
public record RewriteResult(
        String method,
        String originalQuery,
        RewriteProposal proposal,
        String backend,
        long latencyMillis
) {
    public RewriteResult {
        method = method == null ? "" : method;
        originalQuery = originalQuery == null ? "" : originalQuery;
        proposal = proposal == null ? RewriteProposal.identity(originalQuery) : proposal;
        backend = backend == null ? "unknown" : backend;
        latencyMillis = Math.max(0, latencyMillis);
    }
}
