package com.esci.rewrite.gate;

import com.esci.rewrite.rewrite.RewriteResult;

import java.util.List;

/**
 * Result of running the five checks.
 *
 * @param effective  the rewrite that retrieval should use (may be identity at L3/L4)
 * @param failures   human-readable check failures, empty at L0
 */
public record GateOutcome(
        FallbackLevel level,
        List<String> failures,
        RewriteResult effective,
        boolean clarification
) {
    public GateOutcome {
        level = level == null ? FallbackLevel.L3 : level;
        failures = failures == null ? List.of() : List.copyOf(failures);
        clarification = clarification || level == FallbackLevel.L4;
    }

    public boolean accepted() {
        return level == FallbackLevel.L0;
    }
}
