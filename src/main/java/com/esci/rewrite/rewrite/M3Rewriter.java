package com.esci.rewrite.rewrite;

/** M3: router + catalog RAG + structured rewrite + gate. */
public final class M3Rewriter extends StructuredRewriter {

    public M3Rewriter() {
        super(true);
    }

    @Override
    public String method() {
        return "M3";
    }
}
