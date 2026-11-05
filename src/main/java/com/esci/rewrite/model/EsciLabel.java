package com.esci.rewrite.model;

/**
 * ESCI relevance grade used by the Amazon ESCI benchmark.
 */
public enum EsciLabel {
    /** Exact: fully satisfies the query intent. */
    E,
    /** Substitute: same intent, but a materially different product. */
    S,
    /** Complement: accessory or companion product. */
    C,
    /** Irrelevant: unrelated to the query. */
    I;

    public static EsciLabel from(String raw) {
        if (raw == null) {
            return I;
        }
        return switch (raw.trim().toUpperCase()) {
            case "E", "EXACT" -> E;
            case "S", "SUBSTITUTE" -> S;
            case "C", "COMPLEMENT" -> C;
            default -> I;
        };
    }

    /** Gain weights for NDCG, fixed once and shared by every method. */
    public int gain() {
        return switch (this) {
            case E -> 3;
            case S -> 2;
            case C -> 1;
            case I -> 0;
        };
    }

    public boolean isRelevant() {
        return this != I;
    }
}
