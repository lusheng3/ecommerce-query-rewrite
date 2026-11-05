package com.esci.rewrite.rewrite;

/** M2: router + structured rewrite + gate, without catalog RAG. */
public final class M2Rewriter extends StructuredRewriter {

    public M2Rewriter() {
        super(false);
    }

    @Override
    public String method() {
        return "M2";
    }
}
