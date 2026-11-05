package com.esci.rewrite.gate;

/**
 * Fallback ladder. The level names are part of the experiment output.
 */
public enum FallbackLevel {
    L0("accept rewrite as-is"),
    L1("rewrite + original hard-constraint filters"),
    L2("dual-path RRF: rewrite + original query"),
    L3("original query only"),
    L4("original query + clarification request");

    private final String description;

    FallbackLevel(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }

    public boolean accepted() {
        return this == L0;
    }
}
